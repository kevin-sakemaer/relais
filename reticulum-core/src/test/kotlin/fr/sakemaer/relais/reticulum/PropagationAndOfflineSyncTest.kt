package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfStamp
import fr.sakemaer.relais.reticulum.lxmf.PropagationSyncClient
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsStamps
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class PropagationAndOfflineSyncTest {

    private class MemCable(
        override val id: String,
    ) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 1_000_000L
        private val online = AtomicBoolean(true)
        override val isOnline: Boolean get() = online.get()
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L

        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()

        var peer: MemCable? = null

        override suspend fun start() { online.set(true) }
        override suspend fun stop() { online.set(false) }

        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            val p = peer ?: return true // black hole if disconnected
            if (!p.isOnline) return true
            p.rxBytes += frame.size
            p._incoming.tryEmit(frame.copyOf())
            return true
        }
    }

    private fun linkCables(a: MemCable, b: MemCable) {
        a.peer = b
        b.peer = a
    }

    private fun CoroutineScope.openInbox(router: LxmfRouter): Pair<Channel<LxmfMessage>, Job> {
        val ch = Channel<LxmfMessage>(Channel.UNLIMITED)
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            router.inboundMessages.collect { ch.trySend(it) }
        }
        return ch to job
    }

    private suspend fun awaitMessages(inbox: Channel<LxmfMessage>, expectedCount: Int): List<LxmfMessage> =
        withTimeout(8_000L) {
            val out = ArrayList<LxmfMessage>(expectedCount)
            repeat(expectedCount) {
                out.add(inbox.receive())
            }
            out
        }

    /**
     * In-memory LXMF Propagation Node implementing the canonical 3-step `/get` protocol
     * (`[null, null]` -> `[wants, [], limit]` -> `[null, haves]`) + inbound Resource store.
     */
    private class MockPropagationNode(
        val transport: RnsTransport,
        val identity: RnsIdentity = RnsIdentity.generate(),
        val requiredStampCost: Int = 0,
    ) {
        val destHash: ByteArray = RnsDestination.destinationHash(
            identity,
            LxmfConstants.APP_NAME,
            LxmfConstants.ASPECT_PROPAGATION,
        )

        // transientIdHex -> (destHex16, transientDataBlobWithOrWithoutStamp)
        val stored = ConcurrentHashMap<String, Pair<String, ByteArray>>()
        val lastValidatedStampValue = ConcurrentHashMap<String, Int>()

        fun start() {
            transport.registerLocalDestination(
                RnsTransport.LocalDestinationHandler(
                    destHash = destHash,
                    identity = identity,
                    onData = {},
                    onLinkRequest = { reqPkt, ifaceId ->
                        RnsLink.acceptInbound(transport, reqPkt, identity, ifaceId) { link ->
                            var identifiedDestHex: String? = null
                            link.onRemoteIdentified = { remoteId ->
                                identifiedDestHex = RelaisCryptoPrimitives.toHexLower(
                                    RnsDestination.destinationHash(
                                        remoteId,
                                        LxmfConstants.APP_NAME,
                                        LxmfConstants.ASPECT_DELIVERY,
                                    ),
                                )
                            }
                            fun storeEnvelope(envelopeBytes: ByteArray): Boolean {
                                val unpacked = runCatching { MinimalMsgPack.unpack(envelopeBytes) }.getOrNull() as? List<*> ?: return false
                                val list = unpacked.getOrNull(1) as? List<*> ?: return false
                                var validCount = 0
                                for (item in list) {
                                    val inner = item as? ByteArray ?: continue
                                    if (inner.size <= 16 + 32 + LxmfConstants.STAMP_SIZE) continue
                                    val targetDestHex = RelaisCryptoPrimitives.toHexLower(inner.copyOfRange(0, 16))
                                    val body = inner.copyOfRange(0, inner.size - LxmfConstants.STAMP_SIZE)
                                    val stamp = inner.copyOfRange(inner.size - LxmfConstants.STAMP_SIZE, inner.size)
                                    val tid = RelaisCryptoPrimitives.sha256(body)
                                    val value = RnsStamps.stampValue(tid, stamp)
                                    if (requiredStampCost > 0 && value < requiredStampCost.toDouble()) continue
                                    lastValidatedStampValue[RelaisCryptoPrimitives.toHexLower(tid)] = kotlin.math.floor(value).toInt()
                                    val tidHex = RelaisCryptoPrimitives.toHexLower(tid)
                                    stored[tidHex] = targetDestHex to body
                                    validCount++
                                }
                                return list.isNotEmpty() && validCount == list.size
                            }

                            val rx = RnsResourceReceiver(link) { _, bytes ->
                                if (!storeEnvelope(bytes)) {
                                    link.close()
                                }
                            }
                            link.onPacketWithRaw = { packet, plaintext ->
                                if (storeEnvelope(plaintext)) {
                                    link.provePacket(packet)
                                } else {
                                    link.sendEncrypted(RnsConstants.CONTEXT_NONE, MinimalMsgPack.pack(listOf(0xF4)))
                                    link.close()
                                }
                            }
                            link.onResourcePacket = { ctx, plaintext -> rx.handlePacket(ctx, plaintext) }
                            link.onRequest = { _, pathHash, reqData ->
                                val getHash = RelaisCryptoPrimitives.sha256("/get".toByteArray()).copyOfRange(0, 16)
                                if (!pathHash.contentEquals(getHash)) {
                                    0xF0
                                } else {
                                    val requesterDest = identifiedDestHex
                                    if (requesterDest == null) {
                                        0xF1 // ERROR_NO_IDENTITY
                                    } else {
                                        val reqList = reqData as? List<*>
                                        val wants = reqList?.getOrNull(0) as? List<*>
                                        val haves = reqList?.getOrNull(1) as? List<*>
                                        when {
                                            wants == null && haves == null -> {
                                                // Step 1: inventory [[transient_id, size], ...]
                                                stored.entries
                                                    .filter { it.value.first == requesterDest }
                                                    .sortedBy { it.value.second.size }
                                                    .map { entry ->
                                                        listOf<Any>(
                                                            RelaisCryptoPrimitives.hexToBytes(entry.key),
                                                            entry.value.second.size,
                                                        )
                                                    }
                                            }
                                            wants == null && haves != null -> {
                                                // Step 3: purge acknowledged haves
                                                for (h in haves) {
                                                    val hb = h as? ByteArray ?: continue
                                                    stored.remove(RelaisCryptoPrimitives.toHexLower(hb))
                                                }
                                                0
                                            }
                                            wants != null -> {
                                                // Step 2: return requested transient blobs
                                                wants.mapNotNull { w ->
                                                    val wb = w as? ByteArray ?: return@mapNotNull null
                                                    stored[RelaisCryptoPrimitives.toHexLower(wb)]?.second
                                                }
                                            }
                                            else -> 0
                                        }
                                    }
                                }
                            }
                        }
                    },
                ),
            )
        }
    }

    @Test
    fun decodePropagationAnnounceAppData_parsesLxmf05MetadataAndStampCost() {
        val pnMeta = linkedMapOf<Int, Any>(
            0x01 to "Quad4 PN".toByteArray(Charsets.UTF_8),
            0x00 to "0.9.4".toByteArray(Charsets.UTF_8),
        )
        val appData05 = MinimalMsgPack.pack(
            listOf<Any?>(
                false,
                1760000000L,
                true,
                256,
                10240,
                listOf(16, 3, 18),
                pnMeta,
            ),
        )
        val parsed = LxmaUriCodec.decodePropagationAnnounceAppData(appData05)
        assertEquals("Quad4 PN", parsed.displayName)
        assertTrue(parsed.active)
        assertEquals(256, parsed.perTransferLimitKb)
        assertEquals(16, parsed.stampCost)

        // Integer stamp_cost variant
        val appDataInt = MinimalMsgPack.pack(
            listOf<Any?>(
                false,
                1760000000L,
                true,
                512,
                10240,
                12,
                mapOf(1 to "Alpine Relay".toByteArray(Charsets.UTF_8)),
            ),
        )
        val parsedInt = LxmaUriCodec.decodePropagationAnnounceAppData(appDataInt)
        assertEquals("Alpine Relay", parsedInt.displayName)
        assertEquals(12, parsedInt.stampCost)

        // Legacy delivery-style announce fallback
        val legacy = LxmaUriCodec.encodeAnnounceAppData("Legacy PN", stampCost = 6)
        val parsedLegacy = LxmaUriCodec.decodePropagationAnnounceAppData(legacy)
        assertEquals("Legacy PN", parsedLegacy.displayName)
        assertEquals(6, parsedLegacy.stampCost)
    }

    @Test
    fun propagationSync_3StepProtocol_fetchesInlineAndLargeResourceBlobs_andAcksHaves() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()

        val pnTransport = RnsTransport()
        val bobTransport = RnsTransport()
        val pnCable = MemCable("pn-bus")
        val bobCable = MemCable("bob-bus")
        linkCables(pnCable, bobCable)
        pnTransport.registerInterface(pnCable)
        bobTransport.registerInterface(bobCable)

        val pn = MockPropagationNode(pnTransport)
        pn.start()

        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob").apply { start() }
        val aliceRouter = LxmfRouter(RnsTransport(), aliceId, "Alice")
        bobTransport.pathTable.rememberIdentity(pn.destHash, pn.identity)
        bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)

        // Pre-seed two stored messages for Bob: 1 small text + 1 large 2.5KB photo (triggers RnsResource response!)
        val bobDelivery = bobRouter.deliveryDestHash
        val aliceDelivery = aliceRouter.deliveryDestHash

        val msg1 = LxmfMessage(
            destinationHash = bobDelivery,
            sourceHash = aliceDelivery,
            timestampSeconds = 1760000001.0,
            title = "",
            content = "offline hello #1",
        )
        val packed1 = LxmfCodec.packDirect(msg1, aliceId)
        val blob1 = bobDelivery + bobId.encrypt(packed1.opportunisticBytes)
        val tid1 = RelaisCryptoPrimitives.sha256(blob1)
        pn.stored[RelaisCryptoPrimitives.toHexLower(tid1)] = RelaisCryptoPrimitives.toHexLower(bobDelivery) to blob1

        val photoBytes = ByteArray(2_500) { ((it * 11 + 7) and 0xFF).toByte() }
        val msg2 = LxmfMessage(
            destinationHash = bobDelivery,
            sourceHash = aliceDelivery,
            timestampSeconds = 1760000002.0,
            title = "",
            content = "offline photo #2",
            fields = LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("jpg", photoBytes)),
        )
        val packed2 = LxmfCodec.packDirect(msg2, aliceId)
        val blob2 = bobDelivery + bobId.encrypt(packed2.opportunisticBytes)
        val tid2 = RelaisCryptoPrimitives.sha256(blob2)
        pn.stored[RelaisCryptoPrimitives.toHexLower(tid2)] = RelaisCryptoPrimitives.toHexLower(bobDelivery) to blob2

        val (bobInbox, inboxJob) = openInbox(bobRouter)
        val client = PropagationSyncClient(bobRouter)
        val outcome = client.syncMessages(pn.destHash)
        assertTrue("Sync must succeed: ${outcome.error}", outcome.success)
        assertEquals(2, outcome.fetchedCount)

        val received = awaitMessages(bobInbox, 2)
        val byHash = received.associateBy { it.messageHashHex }
        val rx1 = byHash[RelaisCryptoPrimitives.toHexLower(packed1.messageHash)]
        val rx2 = byHash[RelaisCryptoPrimitives.toHexLower(packed2.messageHash)]
        assertNotNull(rx1)
        assertNotNull(rx2)
        assertEquals("offline hello #1", rx1!!.content)
        assertArrayEquals(photoBytes, LxmfAttachmentsCodec.decodeFields(rx2!!.fields).image!!.bytes)

        // Step 3 ACK ([null, haves]) must have purged both messages from the Propagation Node
        assertTrue("Propagation Node must purge acknowledged haves", pn.stored.isEmpty())

        inboxJob.cancel()
        bobRouter.stop()
        bobTransport.shutdown()
        pnTransport.shutdown()
    }

    @Test
    fun offlineMessage_outboundPropagatedFallbackWithStamp_thenReceiverSyncsOnReconnect() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()

        val aliceTransport = RnsTransport()
        val bobTransport = RnsTransport()
        val pnTransport = RnsTransport()

        val aliceCable = MemCable("alice-to-pn")
        val pnCableForAlice = MemCable("pn-from-alice")
        linkCables(aliceCable, pnCableForAlice)

        val bobCable = MemCable("bob-to-pn")
        val pnCableForBob = MemCable("pn-from-bob")
        linkCables(bobCable, pnCableForBob)

        aliceTransport.registerInterface(aliceCable)
        pnTransport.registerInterface(pnCableForAlice)
        pnTransport.registerInterface(pnCableForBob)
        bobTransport.registerInterface(bobCable)

        // Require propagation stamp cost=4 (fast deterministic PoW in unit test)
        val pn = MockPropagationNode(pnTransport, requiredStampCost = 4)
        pn.start()

        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice").apply {
            propagationNodeDestHash = pn.destHash
            start()
        }
        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob").apply {
            propagationNodeDestHash = pn.destHash
            start()
        }

        // Alice knows Bob's identity & PN's identity + propagation stamp cost,
        // while Bob is offline (no direct path to Bob, and bobCable starts stopped!)
        bobCable.stop()
        aliceTransport.pathTable.rememberIdentity(bobRouter.deliveryDestHash, bobId)
        aliceTransport.pathTable.rememberIdentity(pn.destHash, pn.identity)
        aliceTransport.pathTable.rememberPropagationStampCost(pn.destHash, 4)

        val sendRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            content = "sent while bob was offline",
            opportunisticTimeoutMs = 200L,
            directLinkTimeoutMs = 300L,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED, sendRes.outcome)
        withTimeout(3_000L) {
            while (pn.stored.isEmpty()) {
                delay(20L)
            }
        }
        assertEquals(1, pn.stored.size)
        assertTrue((pn.lastValidatedStampValue.values.firstOrNull() ?: 0) >= 4)

        // Now Bob comes back online and syncs from the Propagation Node
        bobCable.start()
        bobTransport.pathTable.rememberIdentity(pn.destHash, pn.identity)
        bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)

        val (bobInbox, inboxJob) = openInbox(bobRouter)
        val syncOutcome = PropagationSyncClient(bobRouter).syncMessages(pn.destHash)
        assertTrue("Expected Bob reconnect sync to succeed: ${syncOutcome.error}", syncOutcome.success)
        assertEquals(1, syncOutcome.fetchedCount)

        val msgs = awaitMessages(bobInbox, 1)
        assertEquals(sendRes.messageHashHex, msgs.single().messageHashHex)
        assertEquals("sent while bob was offline", msgs.single().content)
        assertTrue(msgs.single().signatureValid)
        assertTrue("PN must purge message after Bob ACKs it", pn.stored.isEmpty())

        inboxJob.cancel()
        bobRouter.stop()
        aliceRouter.stop()
        bobTransport.shutdown()
        aliceTransport.shutdown()
        pnTransport.shutdown()
    }

    @Test
    fun outboundMessage_failsOverFromDeadPrimaryPropagationNodeToBackupAndSyncs() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val deadPnId = RnsIdentity.generate()

        val aliceTransport = RnsTransport()
        val bobTransport = RnsTransport()
        val backupPnTransport = RnsTransport()

        val aliceToDeadPn = MemCable("alice-to-dead-pn") // black hole: peer == null
        val aliceToBackupPn = MemCable("alice-to-backup-pn")
        val backupPnFromAlice = MemCable("backup-pn-from-alice")
        linkCables(aliceToBackupPn, backupPnFromAlice)

        val bobToBackupPn = MemCable("bob-to-backup-pn")
        val backupPnFromBob = MemCable("backup-pn-from-bob")
        linkCables(bobToBackupPn, backupPnFromBob)

        aliceTransport.registerInterface(aliceToDeadPn)
        aliceTransport.registerInterface(aliceToBackupPn)
        backupPnTransport.registerInterface(backupPnFromAlice)
        backupPnTransport.registerInterface(backupPnFromBob)
        bobTransport.registerInterface(bobToBackupPn)

        val deadPnDestHash = RnsDestination.destinationHash(
            deadPnId,
            LxmfConstants.APP_NAME,
            LxmfConstants.ASPECT_PROPAGATION,
        )
        val backupPn = MockPropagationNode(backupPnTransport, requiredStampCost = 4)
        backupPn.start()

        val reportedResults = java.util.Collections.synchronizedList(ArrayList<Pair<String, Boolean>>())
        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice").apply {
            propagationNodeDestHash = deadPnDestHash
            backupPropagationNodesProvider = { listOf(backupPn.destHash) }
            onPropagationDeliveryResult = { dest, ok ->
                reportedResults.add(RelaisCryptoPrimitives.toHexLower(dest) to ok)
            }
            start()
        }
        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob").apply {
            propagationNodeDestHash = backupPn.destHash
            start()
        }

        // Bob is offline; primary PN is unreachable; backup PN is healthy
        bobToBackupPn.stop()
        aliceTransport.pathTable.rememberIdentity(bobRouter.deliveryDestHash, bobId)
        aliceTransport.pathTable.rememberIdentity(deadPnDestHash, deadPnId)
        aliceTransport.pathTable.rememberIdentity(backupPn.destHash, backupPn.identity)
        aliceTransport.pathTable.rememberPropagationStampCost(backupPn.destHash, 4)

        val sendRes = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            content = "failover via backup propagation node",
            opportunisticTimeoutMs = 150L,
            directLinkTimeoutMs = 400L,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED, sendRes.outcome)

        val deadHex = RelaisCryptoPrimitives.toHexLower(deadPnDestHash)
        val backupHex = RelaisCryptoPrimitives.toHexLower(backupPn.destHash)
        assertEquals(listOf(deadHex to false, backupHex to true), reportedResults.toList())

        withTimeout(3_000L) {
            while (backupPn.stored.isEmpty()) {
                delay(20L)
            }
        }
        assertEquals(1, backupPn.stored.size)

        // Bob comes online and syncs from the backup Propagation Node
        bobToBackupPn.start()
        bobTransport.pathTable.rememberIdentity(backupPn.destHash, backupPn.identity)
        bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)

        val (bobInbox, inboxJob) = openInbox(bobRouter)
        val syncOutcome = PropagationSyncClient(bobRouter).syncMessages(backupPn.destHash)
        assertTrue("Expected Bob sync from backup PN to succeed: ${syncOutcome.error}", syncOutcome.success)
        assertEquals(1, syncOutcome.fetchedCount)

        val msgs = awaitMessages(bobInbox, 1)
        assertEquals(sendRes.messageHashHex, msgs.single().messageHashHex)
        assertEquals("failover via backup propagation node", msgs.single().content)
        assertTrue(msgs.single().signatureValid)

        inboxJob.cancel()
        bobRouter.stop()
        aliceRouter.stop()
        bobTransport.shutdown()
        aliceTransport.shutdown()
        backupPnTransport.shutdown()
    }
}
