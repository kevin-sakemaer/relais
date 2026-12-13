package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.PathTable
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class OutboundDeliveryAntiRegressionTest {

    private class ScriptedInterface(
        override val id: String,
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY,
        private val onlineFlag: Boolean = true,
        private val acceptSendResult: Boolean = true,
        private val dropFrames: Boolean = false,
    ) : RnsInterface {
        override val name: String = id
        override val bitrateBps: Long = 1_000_000L
        private val online = AtomicBoolean(onlineFlag)
        override val isOnline: Boolean get() = online.get()
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L

        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()

        val sentRawFrames = CopyOnWriteArrayList<ByteArray>()
        var peer: ScriptedInterface? = null

        override suspend fun start() {
            online.set(true)
        }

        override suspend fun stop() {
            online.set(false)
        }

        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            sentRawFrames += frame.copyOf()
            if (!acceptSendResult) return false
            txBytes += frame.size
            if (!dropFrames) {
                val p = peer
                if (p != null) {
                    p.rxBytes += frame.size
                    p._incoming.tryEmit(frame.copyOf())
                }
            }
            return true
        }
    }

    private fun linkedPair(idA: String, idB: String, kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY): Pair<ScriptedInterface, ScriptedInterface> {
        val a = ScriptedInterface(idA, kind = kind)
        val b = ScriptedInterface(idB, kind = kind)
        a.peer = b
        b.peer = a
        return a to b
    }

    private fun CoroutineScope.openInbox(router: LxmfRouter): Pair<Channel<LxmfMessage>, Job> {
        val ch = Channel<LxmfMessage>(Channel.UNLIMITED)
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            router.inboundMessages.collect { ch.trySend(it) }
        }
        return ch to job
    }

    private suspend fun awaitMessage(inbox: Channel<LxmfMessage>, expectedHashHex: String): LxmfMessage =
        withTimeout(6_000L) {
            var matched: LxmfMessage? = null
            while (matched == null) {
                val msg = inbox.receive()
                if (msg.messageHashHex == expectedHashHex) {
                    matched = msg
                }
            }
            matched
        }

    @Test
    fun transportShutdown_doesNotCancelParentScope_andAllowsRestartAndSend() = runBlocking {
        val parentScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val transport1 = RnsTransport(scope = parentScope)
            transport1.shutdown()
            assertTrue("RnsTransport.shutdown() must NOT cancel caller parentScope", parentScope.isActive)

            val (ifaceA, ifaceB) = linkedPair("lan-a", "lan-b", RnsInterface.Kind.AUTO_LAN)
            val aliceId = RnsIdentity.generate()
            val bobId = RnsIdentity.generate()

            val transport2 = RnsTransport(scope = parentScope)
            val bobTransport = RnsTransport(scope = parentScope)
            transport2.registerInterface(ifaceA)
            bobTransport.registerInterface(ifaceB)

            val aliceRouter = LxmfRouter(transport2, aliceId, "Alice")
            val bobRouter = LxmfRouter(bobTransport, bobId, "Bob")
            aliceRouter.start()
            bobRouter.start()
            val (bobInbox, bobInboxJob) = openInbox(bobRouter)

            // Seed identities cleanly
            transport2.pathTable.rememberIdentity(bobRouter.deliveryDestHash, bobId)
            bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)

            val res = aliceRouter.sendMessage(
                destinationHash16 = bobRouter.deliveryDestHash,
                content = "post-restart-hello",
            )
            assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, res.outcome)

            val received = awaitMessage(bobInbox, res.messageHashHex)
            assertEquals("post-restart-hello", received.content)

            bobInboxJob.cancel()
            bobRouter.stop()
            aliceRouter.stop()
            bobTransport.shutdown()
            transport2.shutdown()
            assertTrue(parentScope.isActive)
        } finally {
            parentScope.cancel()
        }
    }

    @Test
    fun sendPacket_fallsBackToHealthyInterface_whenCachedInterfaceReturnsFalse() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()

        val aliceTransport = RnsTransport()
        val bobTransport = RnsTransport()

        // Simulates AndroidBleMeshDriver with gattServer != null (isOnline == true) and 0 peers (sendFrame == false)
        val bleZeroPeers = ScriptedInterface(
            id = "ble_mesh",
            kind = RnsInterface.Kind.BLE_MESH,
            onlineFlag = true,
            acceptSendResult = false,
        )
        val (autoAlice, autoBob) = linkedPair("auto_lan", "auto_lan_bob", RnsInterface.Kind.AUTO_LAN)
        aliceTransport.registerInterface(bleZeroPeers)
        aliceTransport.registerInterface(autoAlice)
        bobTransport.registerInterface(autoBob)

        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice")
        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob")
        aliceRouter.start()
        bobRouter.start()
        val (bobInbox, bobInboxJob) = openInbox(bobRouter)

        aliceTransport.pathTable.rememberIdentity(bobRouter.deliveryDestHash, bobId)
        bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)
        aliceTransport.pathTable.updatePath(bobRouter.deliveryDestHash, nextHop = null, hops = 1, interfaceId = "ble_mesh")

        val textRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            content = "fallback text over auto_lan",
            opportunisticTimeoutMs = 1_500L,
            directLinkTimeoutMs = 2_500L,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, textRes.outcome)
        val rxText = awaitMessage(bobInbox, textRes.messageHashHex)
        assertEquals("fallback text over auto_lan", rxText.content)

        // Now force image attachment (> 300B -> Direct Link) while path still points to failing ble_mesh
        aliceTransport.pathTable.updatePath(bobRouter.deliveryDestHash, nextHop = null, hops = 1, interfaceId = "ble_mesh")
        val imgBytes = ByteArray(2_560) { ((it * 13 + 5) and 0xFF).toByte() }
        val imgRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            fields = LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("jpg", imgBytes)),
            directLinkTimeoutMs = 2_500L,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, imgRes.outcome)
        val rxImg = awaitMessage(bobInbox, imgRes.messageHashHex)
        val decodedImg = LxmfAttachmentsCodec.decodeFields(rxImg.fields).image
        assertNotNull(decodedImg)
        assertArrayEquals(imgBytes, decodedImg!!.bytes)

        bobInboxJob.cancel()
        bobRouter.stop()
        aliceRouter.stop()
        bobTransport.shutdown()
        aliceTransport.shutdown()
    }

    @Test
    fun sendPacket_multiHopDeadCachedPath_fallsBackWithHeader1() = runBlocking {
        val transport = RnsTransport()
        val deadTcp = ScriptedInterface(
            id = "tcp_dead",
            kind = RnsInterface.Kind.TCP_CLIENT,
            onlineFlag = true,
            acceptSendResult = false,
        )
        val healthyLan = ScriptedInterface(
            id = "auto_lan",
            kind = RnsInterface.Kind.AUTO_LAN,
            onlineFlag = true,
            acceptSendResult = true,
        )
        transport.registerInterface(deadTcp)
        transport.registerInterface(healthyLan)

        val destHash = RelaisCryptoPrimitives.randomBytes(RnsConstants.TRUNCATED_HASH_BYTES)
        val relayHash = RelaisCryptoPrimitives.randomBytes(RnsConstants.TRUNCATED_HASH_BYTES)
        transport.pathTable.updatePath(destHash, nextHop = relayHash, hops = 2, interfaceId = "tcp_dead")

        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            destinationType = RnsConstants.DEST_SINGLE,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = destHash,
            context = RnsConstants.CONTEXT_NONE,
            data = "payload-123".toByteArray(),
        )
        assertTrue(transport.sendPacket(pkt))
        assertEquals(1, deadTcp.sentRawFrames.size)
        assertEquals(1, healthyLan.sentRawFrames.size)

        val deadUnpacked = RnsPacket.unpack(deadTcp.sentRawFrames[0])!!
        assertEquals(RnsConstants.HEADER_2, deadUnpacked.headerType)
        assertArrayEquals(relayHash, deadUnpacked.transportId)

        val fallbackUnpacked = RnsPacket.unpack(healthyLan.sentRawFrames[0])!!
        assertEquals(RnsConstants.HEADER_1, fallbackUnpacked.headerType)
        assertNull(fallbackUnpacked.transportId)

        transport.shutdown()
    }

    @Test
    fun sendText_recoversFromBlackHoleCachedPath_andHealsPathTable() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()

        val aliceTransport = RnsTransport()
        val bobTransport = RnsTransport()

        // Black-hole interface: sendFrame returns true (e.g., another BLE peer connected), but drops all frames.
        val bleBlackHole = ScriptedInterface(
            id = "ble_mesh",
            kind = RnsInterface.Kind.BLE_MESH,
            onlineFlag = true,
            acceptSendResult = true,
            dropFrames = true,
        )
        val (tcpAlice, tcpBob) = linkedPair("tcp_lan", "tcp_lan_bob", RnsInterface.Kind.TCP_CLIENT)
        aliceTransport.registerInterface(bleBlackHole)
        aliceTransport.registerInterface(tcpAlice)
        bobTransport.registerInterface(tcpBob)

        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice")
        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob")
        aliceRouter.start()
        bobRouter.start()
        val (bobInbox, bobInboxJob) = openInbox(bobRouter)

        aliceTransport.pathTable.rememberIdentity(bobRouter.deliveryDestHash, bobId)
        bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)
        aliceTransport.pathTable.updatePath(bobRouter.deliveryDestHash, nextHop = null, hops = 1, interfaceId = "ble_mesh")

        val res = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            content = "heal-from-blackhole",
            opportunisticTimeoutMs = 250L,
            directLinkTimeoutMs = 2_000L,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, res.outcome)

        val rx = awaitMessage(bobInbox, res.messageHashHex)
        assertEquals("heal-from-blackhole", rx.content)
        assertEquals(
            "tcp_lan",
            aliceTransport.pathTable.getPath(bobRouter.deliveryDestHash)?.interfaceId,
        )

        bobInboxJob.cancel()
        bobRouter.stop()
        aliceRouter.stop()
        bobTransport.shutdown()
        aliceTransport.shutdown()
    }

    @Test
    fun sendAttachments_photoFileVoice_recoverFromBlackHoleCachedPath() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()

        val aliceTransport = RnsTransport()
        val bobTransport = RnsTransport()

        val bleBlackHole = ScriptedInterface(
            id = "ble_mesh",
            kind = RnsInterface.Kind.BLE_MESH,
            onlineFlag = true,
            acceptSendResult = true,
            dropFrames = true,
        )
        val (tcpAlice, tcpBob) = linkedPair("tcp_lan", "tcp_lan_bob", RnsInterface.Kind.TCP_CLIENT)
        aliceTransport.registerInterface(bleBlackHole)
        aliceTransport.registerInterface(tcpAlice)
        bobTransport.registerInterface(tcpBob)

        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice")
        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob")
        aliceRouter.start()
        bobRouter.start()
        val (bobInbox, bobInboxJob) = openInbox(bobRouter)

        aliceTransport.pathTable.rememberIdentity(bobRouter.deliveryDestHash, bobId)
        bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)

        // 1. Photo (> 300B)
        aliceTransport.pathTable.updatePath(bobRouter.deliveryDestHash, nextHop = null, hops = 1, interfaceId = "ble_mesh")
        val photoBytes = ByteArray(3_072) { ((it * 7 + 1) and 0xFF).toByte() }
        val photoRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            fields = LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("jpg", photoBytes)),
            directLinkTimeoutMs = 800L,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, photoRes.outcome)
        val rxPhoto = awaitMessage(bobInbox, photoRes.messageHashHex)
        val decPhoto = LxmfAttachmentsCodec.decodeFields(rxPhoto.fields).image
        assertNotNull(decPhoto)
        assertEquals("jpg", decPhoto!!.formatExt)
        assertArrayEquals(photoBytes, decPhoto.bytes)
        assertEquals("tcp_lan", aliceTransport.pathTable.getPath(bobRouter.deliveryDestHash)?.interfaceId)

        // 2. File (> 300B)
        aliceTransport.pathTable.updatePath(bobRouter.deliveryDestHash, nextHop = null, hops = 1, interfaceId = "ble_mesh")
        val fileBytes = ByteArray(4_096) { ((it * 19 + 3) and 0xFF).toByte() }
        val fileRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            fields = LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment("report.pdf", fileBytes))),
            directLinkTimeoutMs = 800L,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, fileRes.outcome)
        val rxFile = awaitMessage(bobInbox, fileRes.messageHashHex)
        val decFiles = LxmfAttachmentsCodec.decodeFields(rxFile.fields).files
        assertEquals(1, decFiles.size)
        assertEquals("report.pdf", decFiles[0].fileName)
        assertArrayEquals(fileBytes, decFiles[0].bytes)
        assertEquals("tcp_lan", aliceTransport.pathTable.getPath(bobRouter.deliveryDestHash)?.interfaceId)

        // 3. Voice note Opus (> 300B)
        aliceTransport.pathTable.updatePath(bobRouter.deliveryDestHash, nextHop = null, hops = 1, interfaceId = "ble_mesh")
        val voiceBytes = ByteArray(3_072) { ((it * 29 + 11) and 0xFF).toByte() }
        val voiceRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            fields = LxmfAttachmentsCodec.encodeFields(
                audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, voiceBytes),
            ),
            directLinkTimeoutMs = 800L,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, voiceRes.outcome)
        val rxVoice = awaitMessage(bobInbox, voiceRes.messageHashHex)
        val decAudio = LxmfAttachmentsCodec.decodeFields(rxVoice.fields).audio
        assertNotNull(decAudio)
        assertEquals(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, decAudio!!.mode)
        assertArrayEquals(voiceBytes, decAudio.bytes)
        assertEquals("tcp_lan", aliceTransport.pathTable.getPath(bobRouter.deliveryDestHash)?.interfaceId)

        bobInboxJob.cancel()
        bobRouter.stop()
        aliceRouter.stop()
        bobTransport.shutdown()
        aliceTransport.shutdown()
    }

    @Test
    fun sendAllFourMediaTypes_textPhotoFileVoice_andReaction_e2eAntiRegression() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val (ifaceA, ifaceB) = linkedPair("e2e-a", "e2e-b")
        val aliceTransport = RnsTransport()
        val bobTransport = RnsTransport()
        aliceTransport.registerInterface(ifaceA)
        bobTransport.registerInterface(ifaceB)

        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice")
        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob")
        aliceRouter.start()
        bobRouter.start()
        val (bobInbox, bobInboxJob) = openInbox(bobRouter)

        aliceTransport.pathTable.rememberIdentity(bobRouter.deliveryDestHash, bobId)
        bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)

        // 1. Text + reply fields
        val replyTarget = RelaisCryptoPrimitives.toHexLower(RelaisCryptoPrimitives.randomBytes(32))
        var preHashText: String? = null
        val textRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            content = "hello with reply",
            fields = LxmfInteractionCodec.encodeReplyFields(replyTarget, "original snippet"),
            onMessageHashComputed = { preHashText = it },
        )
        assertEquals(textRes.messageHashHex, preHashText)
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, textRes.outcome)
        val rxText = awaitMessage(bobInbox, textRes.messageHashHex)
        assertEquals("hello with reply", rxText.content)
        val decReply = LxmfInteractionCodec.decodeReply(rxText.fields)
        assertNotNull(decReply)
        assertEquals(replyTarget, decReply!!.replyToHashHex)
        assertEquals("original snippet", decReply.replyQuote)

        // 2. Reaction
        var preHashReact: String? = null
        val reactRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            fields = LxmfInteractionCodec.encodeReactionFields(textRes.messageHashHex, "🔥"),
            onMessageHashComputed = { preHashReact = it },
        )
        assertEquals(reactRes.messageHashHex, preHashReact)
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, reactRes.outcome)
        val rxReact = awaitMessage(bobInbox, reactRes.messageHashHex)
        val decReact = LxmfInteractionCodec.decodeReaction(rxReact.fields)
        assertNotNull(decReact)
        assertEquals(textRes.messageHashHex, decReact!!.targetHashHex)
        assertEquals("🔥", decReact.emoji)

        // 3. Photo
        val imgBytes = ByteArray(2_048) { (it and 0xFF).toByte() }
        var preHashImg: String? = null
        val imgRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            fields = LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("webp", imgBytes)),
            onMessageHashComputed = { preHashImg = it },
        )
        assertEquals(imgRes.messageHashHex, preHashImg)
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, imgRes.outcome)
        val rxImg = awaitMessage(bobInbox, imgRes.messageHashHex)
        val decImg = LxmfAttachmentsCodec.decodeFields(rxImg.fields).image!!
        assertEquals("webp", decImg.formatExt)
        assertArrayEquals(imgBytes, decImg.bytes)

        // 4. File
        val docBytes = "PDF-anti-regression-payload-".repeat(40).toByteArray()
        var preHashFile: String? = null
        val fileRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            fields = LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment("brief.txt", docBytes))),
            onMessageHashComputed = { preHashFile = it },
        )
        assertEquals(fileRes.messageHashHex, preHashFile)
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, fileRes.outcome)
        val rxFile = awaitMessage(bobInbox, fileRes.messageHashHex)
        val decFile = LxmfAttachmentsCodec.decodeFields(rxFile.fields).files.single()
        assertEquals("brief.txt", decFile.fileName)
        assertArrayEquals(docBytes, decFile.bytes)

        // 5. Voice note
        val voiceBytes = ByteArray(1_600) { ((it * 3) and 0xFF).toByte() }
        var preHashVoice: String? = null
        val voiceRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            fields = LxmfAttachmentsCodec.encodeFields(
                audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, voiceBytes),
            ),
            onMessageHashComputed = { preHashVoice = it },
        )
        assertEquals(voiceRes.messageHashHex, preHashVoice)
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, voiceRes.outcome)
        val rxVoice = awaitMessage(bobInbox, voiceRes.messageHashHex)
        val decVoice = LxmfAttachmentsCodec.decodeFields(rxVoice.fields).audio!!
        assertEquals(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, decVoice.mode)
        assertArrayEquals(voiceBytes, decVoice.bytes)

        bobInboxJob.cancel()
        bobRouter.stop()
        aliceRouter.stop()
        bobTransport.shutdown()
        aliceTransport.shutdown()
    }

    @Test
    fun pathTable_invalidatePath_clearsRouteButPreservesIdentityAndStamps() {
        val pt = PathTable()
        val id = RnsIdentity.generate()
        val dest = RelaisCryptoPrimitives.randomBytes(RnsConstants.TRUNCATED_HASH_BYTES)
        val ratchet = RelaisCryptoPrimitives.randomBytes(RnsConstants.RATCHET_BYTES)

        pt.updatePath(dest, nextHop = null, hops = 1, interfaceId = "ble_mesh")
        pt.rememberIdentity(dest, id, ratchet)
        pt.rememberLinkCost(dest, 12.0)
        pt.rememberLxmfStampCost(dest, 8)

        assertTrue(pt.hasPath(dest))
        assertNotNull(pt.invalidatePath(dest))
        assertFalse(pt.hasPath(dest))
        assertNull(pt.getPath(dest))

        assertNotNull(pt.recallIdentity(dest))
        assertArrayEquals(id.publicKey, pt.recallIdentity(dest)!!.publicKey)
        assertArrayEquals(ratchet, pt.recallRatchet(dest))
        assertEquals(12.0, pt.recallLinkCost(dest)!!, 0.001)
        assertEquals(8, pt.recallLxmfStampCost(dest))
    }

    @Test
    fun tcpClientInterface_nudgeReconnect_interruptsLongBackoff() = runBlocking {
        val reservedPort = ServerSocket(0).use { it.localPort }
        val iface = TcpClientInterface(
            id = "tcp_test",
            name = "test",
            host = "127.0.0.1",
            port = reservedPort,
            initialBackoffMs = 15_000L,
        )
        var server: ServerSocket? = null
        var acceptedClient: Socket? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            iface.start()
            delay(200L) // allow initial ECONNREFUSED attempt to enter the 15s backoff sleep
            assertFalse(iface.isOnline)

            server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("127.0.0.1", reservedPort))
            }
            val acceptJob = scope.launch {
                acceptedClient = runCatching { server.accept() }.getOrNull()
            }

            iface.nudgeReconnect()
            withTimeout(2_000L) {
                while (!iface.isOnline) {
                    delay(25L)
                }
            }
            acceptJob.join()
            assertTrue(iface.isOnline)
        } finally {
            runCatching { iface.stop() }
            runCatching { acceptedClient?.close() }
            runCatching { server?.close() }
            scope.cancel()
        }
    }
}
