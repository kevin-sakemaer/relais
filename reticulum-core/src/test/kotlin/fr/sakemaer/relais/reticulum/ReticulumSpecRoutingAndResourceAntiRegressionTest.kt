package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.PropagationSyncClient
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.rns.PathState
import fr.sakemaer.relais.reticulum.rns.PathTable
import fr.sakemaer.relais.reticulum.rns.RnsAnnounceTimebase
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsResourceSender
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Anti-regression tests faithfully reproducing real multi-hop Reticulum (`rnsd`) routing
 * and resource transfer behavior per RNS 1.6.2, LXMF 1.3.2, and LXST 0.6.2.
 */
class ReticulumSpecRoutingAndResourceAntiRegressionTest {

    /**
     * In-memory model of `rnsd` (`RNS/Transport.py` 1.6.2):
     * - Relays client announces to other attached clients as `HEADER_2(transportId = relayId, hops = 1)`
     *   (so receiving clients see `hops == 2` after inbound hop increment).
     * - Enforces `RNS/Transport.py:2396`: drops client->client `PKT_LINKREQUEST` and `PKT_DATA` if
     *   `headerType != HEADER_2` or `transportId != relayId` when destination is only reachable via relay.
     * - Tracks `link_table` on `PKT_LINKREQUEST` and forwards responder `CONTEXT_LRPROOF` back to
     *   initiator as `HEADER_1` (`transportId == null`, `hops = 1` -> receiver sees `hops = 2`)
     *   per `RNS/Link.py:483` & `RNS/Transport.py:3058-3062`.
     */
    private class SimulatedRnsRelay(
        val relayId: ByteArray = RelaisCryptoPrimitives.randomBytes(16),
    ) {
        val clients = ConcurrentHashMap<String, RelayPeerInterface>()
        val pathDestToClientId = ConcurrentHashMap<String, String>()
        val linkTable = ConcurrentHashMap<String, LinkRoute>() // linkIdHex -> initiator/responder ports
        val droppedClientHeader1Count = AtomicInteger(0)
        val relayedPackets = CopyOnWriteArrayList<RnsPacket>()

        @Volatile
        var dropNextResourceAdvCount: Int = 0

        data class LinkRoute(
            val initiatorClientId: String,
            val responderClientId: String,
        )

        inner class RelayPeerInterface(
            val clientId: String,
            override val id: String = "tcp_sakemare",
            override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT,
        ) : RnsInterface {
            override val name: String = id
            override val bitrateBps: Long = 10_000_000L
            private val online = AtomicBoolean(true)
            override val isOnline: Boolean get() = online.get()
            override var txBytes: Long = 0L
            override var rxBytes: Long = 0L
            private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)
            override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
            val sentFrames = CopyOnWriteArrayList<ByteArray>()

            override suspend fun start() { online.set(true) }
            override suspend fun stop() { online.set(false) }

            suspend fun injectInbound(raw: ByteArray) {
                rxBytes += raw.size
                _incoming.emit(raw)
            }

            override suspend fun sendFrame(frame: ByteArray): Boolean {
                if (!isOnline) return false
                txBytes += frame.size
                sentFrames += frame.copyOf()
                onClientOutbound(clientId, frame)
                return true
            }
        }

        fun attach(clientId: String, interfaceId: String = "tcp_sakemare"): RelayPeerInterface =
            RelayPeerInterface(clientId, interfaceId).also { clients[clientId] = it }

        private suspend fun onClientOutbound(senderClientId: String, raw: ByteArray) {
            val pkt = RnsPacket.unpack(raw) ?: return
            relayedPackets += pkt
            val destHex = RelaisCryptoPrimitives.toHexLower(pkt.destinationHash)

            if (pkt.packetType == RnsConstants.PKT_ANNOUNCE) {
                pathDestToClientId[destHex] = senderClientId
                val forwarded = pkt.copy(
                    headerType = RnsConstants.HEADER_2,
                    propagationType = RnsConstants.PROPAGATION_TRANSPORT,
                    transportId = relayId,
                    hops = (pkt.hops + 1).coerceAtMost(255),
                ).pack()
                for ((cid, iface) in clients) {
                    if (cid != senderClientId) iface.injectInbound(forwarded)
                }
                return
            }

            if (pkt.destinationType == RnsConstants.DEST_PLAIN &&
                pkt.destinationHash.contentEquals(RnsTransport.PATH_REQUEST_DEST_HASH)
            ) {
                val fwd = pkt.withIncrementedHop().pack()
                for ((cid, iface) in clients) {
                    if (cid != senderClientId) iface.injectInbound(fwd)
                }
                return
            }

            if (pkt.destinationType == RnsConstants.DEST_LINK) {
                val route = linkTable[destHex] ?: return
                if (pkt.packetType == RnsConstants.PKT_PROOF && pkt.context == RnsConstants.CONTEXT_LRPROOF) {
                    // Per RNS/Link.py:483 & RNS/Transport.py:3058-3062: LRPROOF arrives at initiator as HEADER_1!
                    val lrProof = pkt.copy(
                        headerType = RnsConstants.HEADER_1,
                        propagationType = RnsConstants.PROPAGATION_BROADCAST,
                        transportId = null,
                        hops = 1,
                    ).pack()
                    clients[route.initiatorClientId]?.injectInbound(lrProof)
                    return
                }
                val targetClientId = when (senderClientId) {
                    route.initiatorClientId -> route.responderClientId
                    route.responderClientId -> route.initiatorClientId
                    else -> return
                }
                if (pkt.context == RnsConstants.CONTEXT_RESOURCE_ADV && dropNextResourceAdvCount > 0) {
                    dropNextResourceAdvCount--
                    return
                }
                val fwd = pkt.withIncrementedHop().pack()
                clients[targetClientId]?.injectInbound(fwd)
                return
            }

            // Enforce RNS/Transport.py:2396: client->client single-dest data or linkrequest MUST carry HEADER_2(relayId)
            val isAddressedToRelay = pkt.headerType == RnsConstants.HEADER_2 &&
                pkt.transportId != null &&
                pkt.transportId!!.contentEquals(relayId)
            if (!isAddressedToRelay) {
                droppedClientHeader1Count.incrementAndGet()
                return
            }

            val targetClientId = pathDestToClientId[destHex] ?: return
            val targetIface = clients[targetClientId] ?: return

            if (pkt.packetType == RnsConstants.PKT_LINKREQUEST) {
                val linkIdHex = RelaisCryptoPrimitives.toHexLower(RnsLink.computeLinkIdFromRequest(pkt))
                linkTable[linkIdHex] = LinkRoute(initiatorClientId = senderClientId, responderClientId = targetClientId)
            }

            // Transport strips HEADER_2 for the final hop to destination
            val finalHop = pkt.copy(
                headerType = RnsConstants.HEADER_1,
                propagationType = RnsConstants.PROPAGATION_BROADCAST,
                transportId = null,
                hops = (pkt.hops + 1).coerceAtMost(255),
            ).pack()
            targetIface.injectInbound(finalHop)
        }
    }

    private class CapturingInterface(
        override val id: String,
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT,
    ) : RnsInterface {
        override val name: String = id
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        val sentPackets = CopyOnWriteArrayList<RnsPacket>()

        override suspend fun start() { isOnline = true }
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            RnsPacket.unpack(frame)?.let { sentPackets += it }
            return true
        }
    }

    @Test
    fun lrProofHeader1PreservesMultiHopNextHopAndAllowsSecondLinkAndFileTransfer() = runBlocking {
        val relay = SimulatedRnsRelay()
        val brightCaribouTransport = RnsTransport()
        val colibriCurieuxTransport = RnsTransport()
        val brightIf = relay.attach("bright_caribou")
        val colibriIf = relay.attach("colibri_curieux")
        brightCaribouTransport.registerInterface(brightIf)
        colibriCurieuxTransport.registerInterface(colibriIf)

        val brightId = RnsIdentity.generate()
        val colibriId = RnsIdentity.generate()
        val brightRouter = LxmfRouter(brightCaribouTransport, brightId, "Bright Caribou")
        val colibriRouter = LxmfRouter(colibriCurieuxTransport, colibriId, "Colibri Curieux")
        brightRouter.start()
        colibriRouter.start()

        val colibriInbox = Channel<LxmfMessage>(Channel.UNLIMITED)
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            colibriRouter.inboundMessages.collect { colibriInbox.trySend(it) }
        }
        val brightInbox = Channel<LxmfMessage>(Channel.UNLIMITED)
        val collectBrightJob = launch(start = CoroutineStart.UNDISPATCHED) {
            brightRouter.inboundMessages.collect { brightInbox.trySend(it) }
        }

        try {
            assertTrue(brightRouter.announce())
            assertTrue(colibriRouter.announce())
            withTimeout(3_000L) {
                while (!brightCaribouTransport.pathTable.hasPath(colibriRouter.deliveryDestHash) ||
                    !colibriCurieuxTransport.pathTable.hasPath(brightRouter.deliveryDestHash)
                ) {
                    kotlinx.coroutines.delay(25L)
                }
            }

            // Both peers must see each other at 2 hops with relayId as nextHop
            val initialPathOnColibri = colibriCurieuxTransport.pathTable.getPath(brightRouter.deliveryDestHash)!!
            assertEquals(2, initialPathOnColibri.hops)
            assertArrayEquals(relay.relayId, initialPathOnColibri.nextHop)

            // Link #1: direct message (whose LRPROOF arrives as HEADER_1 from relay)
            val msgResult1 = colibriRouter.sendMessage(
                destinationHash16 = brightRouter.deliveryDestHash,
                title = "t1",
                content = "Message before file transfer",
                preferDirectLink = true,
                allowPropagatedFallback = false,
            )
            assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, msgResult1.outcome)
            withTimeout(3_000L) { brightInbox.receive() }

            // LRPROOF MUST NOT wipe nextHop on Colibri's 2-hop path!
            val pathAfterLink1 = colibriCurieuxTransport.pathTable.getPath(brightRouter.deliveryDestHash)
            assertNotNull(pathAfterLink1)
            assertEquals(2, pathAfterLink1!!.hops)
            assertArrayEquals("nextHop must remain relayId after HEADER_1 LRPROOF", relay.relayId, pathAfterLink1.nextHop)

            // Link #2: 150 KB file transfer MUST succeed on first try without relay dropping HEADER_1
            val payload = ByteArray(150 * 1024) { ((it * 31) and 0xFF).toByte() }
            val result2 = colibriRouter.sendMessage(
                destinationHash16 = brightRouter.deliveryDestHash,
                title = "file",
                content = "file attachment",
                fields = mapOf(LxmfConstants.FIELD_FILE_ATTACHMENTS to listOf(listOf("photo.bin", payload))),
                preferDirectLink = true,
                allowPropagatedFallback = false,
                directLinkTimeoutMs = 6_000L,
            )
            assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, result2.outcome)
            assertEquals(0, relay.droppedClientHeader1Count.get())
            val received = withTimeout(5_000L) { brightInbox.receive() }
            assertEquals("file", received.title)
        } finally {
            collectJob.cancel()
            collectBrightJob.cancel()
            brightRouter.stop()
            colibriRouter.stop()
            brightCaribouTransport.shutdown()
            colibriCurieuxTransport.shutdown()
        }
    }

    @Test
    fun retransmittedResourceSliceAndProofAreNotDroppedBySeenPacketHashes() = runBlocking {
        val transport = RnsTransport()
        val peerId = RnsIdentity.generate()
        val linkId = RelaisCryptoPrimitives.randomBytes(16)
        val link = RnsLink.createOutbound(transport, peerId.identityHash, peerId)
        link.registerWithComputedId(linkId)
        val priv = fr.sakemaer.relais.core.crypto.X25519Curve.generateKeyPair()
        val shared = ByteArray(64) { (it + 1).toByte() }
        link.activateInitiatorFromProof(shared, peerId, "tcp_sakemare")
        priv.wipePrivate()

        val resourceCount = AtomicInteger(0)
        val proofCount = AtomicInteger(0)
        link.onResourcePacket = { ctx, _ ->
            if (ctx == RnsConstants.CONTEXT_RESOURCE) resourceCount.incrementAndGet()
            if (ctx == RnsConstants.CONTEXT_RESOURCE_PRF) proofCount.incrementAndGet()
        }

        val rawSlicePkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            destinationType = RnsConstants.DEST_LINK,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = linkId,
            context = RnsConstants.CONTEXT_RESOURCE,
            data = ByteArray(128) { 0x5A },
        ).pack()
        val rawProofPkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            destinationType = RnsConstants.DEST_LINK,
            packetType = RnsConstants.PKT_PROOF,
            destinationHash = linkId,
            context = RnsConstants.CONTEXT_RESOURCE_PRF,
            data = ByteArray(64) { 0x7B },
        ).pack()

        // Same raw slice delivered twice (retransmission after window miss)
        transport.handleRawInbound(rawSlicePkt, "tcp_sakemare")
        transport.handleRawInbound(rawSlicePkt, "tcp_sakemare")
        // Same deterministic resource proof delivered twice
        transport.handleRawInbound(rawProofPkt, "tcp_sakemare")
        transport.handleRawInbound(rawProofPkt, "tcp_sakemare")

        assertEquals(2, resourceCount.get())
        assertEquals(2, proofCount.get())
        transport.shutdown()
    }

    @Test
    fun resourceAdvertisementRetriesWhenInitialAdvIsLost() = runBlocking {
        val relay = SimulatedRnsRelay()
        relay.dropNextResourceAdvCount = 1 // Drop the very first RESOURCE_ADV
        val senderTransport = RnsTransport()
        val receiverTransport = RnsTransport()
        senderTransport.registerInterface(relay.attach("sender"))
        receiverTransport.registerInterface(relay.attach("receiver"))

        val receiverId = RnsIdentity.generate()
        val receivedData = Channel<ByteArray>(1)
        val destHash = RnsDestination.destinationHash(receiverId, "test", "resource")
        receiverTransport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destHash,
                identity = receiverId,
                onData = {},
                onLinkRequest = { req, iface ->
                    RnsLink.acceptInbound(receiverTransport, req, receiverId, iface) { link ->
                        val rx = RnsResourceReceiver(link) { _, bytes -> receivedData.trySend(bytes) }
                        link.onResourcePacket = { ctx, data -> rx.handlePacket(ctx, data) }
                    }
                },
            ),
        )
        val ann = RnsDestination.buildAnnouncePacket(receiverId, "test", "resource").pack()
        relay.clients["receiver"]!!.sendFrame(ann)
        withTimeout(2_000L) {
            while (!senderTransport.pathTable.hasPath(destHash)) kotlinx.coroutines.delay(20L)
        }

        val link = RnsLink.createOutbound(senderTransport, destHash, receiverId)
        assertTrue(link.establish(timeoutMs = 3_000L))

        val payload = ByteArray(16_384) { (it and 0xFF).toByte() }
        val sent = RnsResourceSender.sendAll(
            link = link,
            payload = payload,
            timeoutMs = 10_000L,
            inactivityTimeoutMs = 8_000L,
        )
        assertTrue("RnsResourceSender must retry lost RESOURCE_ADV and succeed", sent)
        val delivered = withTimeout(3_000L) { receivedData.receive() }
        assertArrayEquals(payload, delivered)

        link.close()
        senderTransport.shutdown()
        receiverTransport.shutdown()
    }

    @Test
    fun unregisteringOldInterfacePurgesStalePathAndNeverLeaksForeignHeader2() = runBlocking {
        val transport = RnsTransport()
        val ifaceA = CapturingInterface("iface_old")
        val ifaceB = CapturingInterface("iface_sakemare")
        transport.registerInterface(ifaceA)
        transport.registerInterface(ifaceB)

        val destHash = RelaisCryptoPrimitives.randomBytes(16)
        val oldHubId = RelaisCryptoPrimitives.randomBytes(16)
        transport.pathTable.updatePath(
            destHash = destHash,
            nextHop = oldHubId,
            hops = 2,
            interfaceId = ifaceA.id,
        )

        // Removing the disabled/old interface MUST prune its paths so packets never leak HEADER_2(oldHubId) onto ifaceB
        transport.unregisterInterface(ifaceA.id)
        assertNull(transport.pathTable.getPath(destHash))

        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            destinationType = RnsConstants.DEST_SINGLE,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = destHash,
            context = RnsConstants.CONTEXT_NONE,
            data = "ping".toByteArray(),
        )
        assertTrue(transport.sendPacket(pkt))
        val sentOnB = ifaceB.sentPackets.single()
        assertEquals(RnsConstants.HEADER_1, sentOnB.headerType)
        assertNull(sentOnB.transportId)
        transport.shutdown()
    }

    @Test
    fun foreignHeader2PacketIsIgnoredBeforeSeenPacketHashCache() = runBlocking {
        val localId = RelaisCryptoPrimitives.randomBytes(16)
        val foreignId = RelaisCryptoPrimitives.randomBytes(16)
        val transport = RnsTransport(localTransportIdHash = localId)
        val identity = RnsIdentity.generate()
        val destHash = RnsDestination.destinationHash(identity, "test", "app")
        val received = AtomicInteger(0)
        transport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destHash,
                identity = identity,
                onData = { received.incrementAndGet() },
            ),
        )

        val payload = "hello".toByteArray()
        val foreignPkt = RnsPacket(
            headerType = RnsConstants.HEADER_2,
            propagationType = RnsConstants.PROPAGATION_TRANSPORT,
            destinationType = RnsConstants.DEST_SINGLE,
            packetType = RnsConstants.PKT_DATA,
            transportId = foreignId,
            destinationHash = destHash,
            context = RnsConstants.CONTEXT_NONE,
            data = payload,
        ).pack()
        val localPkt = RnsPacket(
            headerType = RnsConstants.HEADER_2,
            propagationType = RnsConstants.PROPAGATION_TRANSPORT,
            destinationType = RnsConstants.DEST_SINGLE,
            packetType = RnsConstants.PKT_DATA,
            transportId = localId,
            destinationHash = destHash,
            context = RnsConstants.CONTEXT_NONE,
            data = payload,
        ).pack()

        // Same packetHash arrives first with a foreign transportId (must be ignored WITHOUT poisoning seenPacketHashes)
        transport.handleRawInbound(foreignPkt, "tcp_sakemare")
        assertEquals(0, received.get())

        transport.handleRawInbound(localPkt, "tcp_sakemare")
        assertEquals("Valid copy for our transportId must not be dropped by seenPacketHashes", 1, received.get())
        transport.shutdown()
    }

    @Test
    fun localPathRequestRepliesWithContextPathResponse() = runBlocking {
        val transport = RnsTransport()
        val iface = CapturingInterface("tcp_sakemare")
        transport.registerInterface(iface)

        val id = RnsIdentity.generate()
        val router = LxmfRouter(transport, id, "Test Peer")
        router.start()

        val tag = RelaisCryptoPrimitives.randomBytes(16)
        val reqData = ByteArray(32).apply {
            System.arraycopy(router.deliveryDestHash, 0, this, 0, 16)
            System.arraycopy(tag, 0, this, 16, 16)
        }
        val reqPkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_PLAIN,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = RnsTransport.PATH_REQUEST_DEST_HASH,
            context = RnsConstants.CONTEXT_NONE,
            data = reqData,
        ).pack()

        transport.handleRawInbound(reqPkt, iface.id)
        withTimeout(2_000L) {
            while (iface.sentPackets.isEmpty()) kotlinx.coroutines.delay(20L)
        }

        val reply = iface.sentPackets.firstOrNull { it.packetType == RnsConstants.PKT_ANNOUNCE }
        assertNotNull(reply)
        assertEquals(RnsConstants.CONTEXT_PATH_RESPONSE, reply!!.context)

        router.stop()
        transport.shutdown()
    }

    private fun blobAtTimeSec(timeSec: Long, prefixSeed: Int): ByteArray = ByteArray(10).also { out ->
        for (i in 0 until 5) out[i] = ((prefixSeed + i) and 0xFF).toByte()
        for (i in 0 until 5) out[9 - i] = ((timeSec ushr (i * 8)) and 0xFF).toByte()
    }

    @Test
    fun shorterTwoHopPathIsNotOverwrittenByFiveHopMeshEchoAfterHoldWindow() {
        val pt = PathTable()
        val dest = RelaisCryptoPrimitives.randomBytes(16)
        val relayA = RelaisCryptoPrimitives.randomBytes(16)
        val relayB = RelaisCryptoPrimitives.randomBytes(16)
        val t0Ms = 1_750_000_000_000L
        val t0Sec = t0Ms / 1000L
        val blob1 = blobAtTimeSec(t0Sec, 0x10)

        assertTrue(pt.updatePath(dest, relayA, hops = 2, interfaceId = "tcp_sakemare", nowMs = t0Ms, randomBlob = blob1))

        // 20 minutes (> 15 min) later, a 5-hop echo of the same announce OR cached PATH_RESPONSE MUST NOT overwrite!
        val laterMs = t0Ms + 20L * 60_000L
        assertFalse(pt.updatePath(dest, relayB, hops = 5, interfaceId = "tcp_sakemare", nowMs = laterMs, randomBlob = blob1, isPathResponse = false))
        assertFalse(pt.updatePath(dest, relayB, hops = 5, interfaceId = "tcp_sakemare", nowMs = laterMs + 5_000L, randomBlob = blob1, isPathResponse = true))

        // Even an older distinct announce must be rejected when we already have a newer 2-hop path
        val olderBlob = blobAtTimeSec(t0Sec - 300L, 0x20)
        assertFalse(pt.updatePath(dest, relayB, hops = 5, interfaceId = "tcp_sakemare", nowMs = laterMs + 10_000L, randomBlob = olderBlob, isPathResponse = true))

        val entry = pt.getPath(dest, nowMs = laterMs + 10_000L)
        assertNotNull(entry)
        assertEquals(2, entry!!.hops)
        assertArrayEquals(relayA, entry.nextHop)
    }

    @Test
    fun unresponsivePathAllowsFailoverEvenForSeenBlobAndResponsiveRestores() {
        val pt = PathTable()
        val dest = RelaisCryptoPrimitives.randomBytes(16)
        val relayA = RelaisCryptoPrimitives.randomBytes(16)
        val relayB = RelaisCryptoPrimitives.randomBytes(16)
        val nowMs = 1_750_000_000_000L
        val blob = blobAtTimeSec(nowMs / 1000L, 0x33)

        assertTrue(pt.updatePath(dest, relayA, hops = 2, interfaceId = "tcp_a", nowMs = nowMs, randomBlob = blob))
        assertEquals(PathState.UNKNOWN, pt.getPath(dest, nowMs)?.state)

        assertTrue(pt.markPathResponsive(dest, nowMs + 100L))
        assertEquals(PathState.RESPONSIVE, pt.getPath(dest, nowMs + 100L)?.state)
        assertFalse(pt.updatePath(dest, relayB, hops = 4, interfaceId = "tcp_b", nowMs = nowMs + 200L, randomBlob = blob))

        assertTrue(pt.markPathUnresponsive(dest, nowMs + 300L))
        assertEquals(PathState.UNRESPONSIVE, pt.getPath(dest, nowMs + 300L)?.state)
        assertTrue(pt.updatePath(dest, relayB, hops = 4, interfaceId = "tcp_b", nowMs = nowMs + 400L, randomBlob = blob))
        assertEquals(4, pt.getPath(dest, nowMs + 400L)?.hops)
        assertArrayEquals(relayB, pt.getPath(dest, nowMs + 400L)?.nextHop)
    }

    @Test
    fun randomBlobWindowCapsAt64AndAnnounceTimebaseIsStrictlyMonotonic() {
        val pt = PathTable()
        val dest = RelaisCryptoPrimitives.randomBytes(16)
        val relay = RelaisCryptoPrimitives.randomBytes(16)
        val baseSec = 1_750_000_100L
        for (i in 0 until 70) {
            val b = blobAtTimeSec(baseSec + i, i + 1)
            assertTrue(pt.updatePath(dest, relay, hops = 2, interfaceId = "tcp", nowMs = (baseSec + i) * 1000L, randomBlob = b))
        }
        val entry = pt.getPath(dest, nowMs = (baseSec + 71) * 1000L)!!
        assertEquals(64, entry.randomBlobs.size)

        val destHex = RelaisCryptoPrimitives.toHexLower(dest)
        RnsAnnounceTimebase.resetForTest(destHex)
        val s1 = RnsAnnounceTimebase.nextEmittedTimeSec(destHex, nowSec = 1_750_000_500L)
        val s2 = RnsAnnounceTimebase.nextEmittedTimeSec(destHex, nowSec = 1_750_000_500L)
        val s3 = RnsAnnounceTimebase.nextEmittedTimeSec(destHex, nowSec = 1_750_000_400L)
        assertEquals(1_750_000_500L, s1)
        assertEquals(1_750_000_501L, s2)
        assertEquals(1_750_000_502L, s3)
    }

    @Test
    fun lxmf132DeliveryFractionalCostAndPnSpec132Validation() {
        // Delivery peer_data with [name, intCost, flags(SF_COMPRESSION), fractionalCost]
        val deliveryAppData = MinimalMsgPack.pack(
            listOf<Any?>(
                "Fractional Peer".toByteArray(),
                17L,
                1L,
                16.5,
            ),
        )
        val parsed = LxmaUriCodec.decodeAnnounceAppData(deliveryAppData)
        assertEquals("Fractional Peer", parsed.displayName)
        assertEquals(17, parsed.stampCost)
        assertEquals(16.5, parsed.stampCostExact!!, 1e-6)
        assertTrue(parsed.compressionSupported)

        // PN announce with LXMF 1.3.2 PN_META_IMPL_NAME (0xFE) & PN_META_VERSION (0x00)
        val pnValid = MinimalMsgPack.pack(
            listOf<Any?>(
                false,
                1_750_000_000L,
                true,
                256L,
                1024L,
                listOf(16L, 3L, 18L),
                mapOf<Any?, Any?>(
                    LxmaUriCodec.PN_META_VERSION to "1.3.2".toByteArray(),
                    LxmaUriCodec.PN_META_NAME to "SAKEMARE PN".toByteArray(),
                    LxmaUriCodec.PN_META_IMPL_NAME to "lxmd".toByteArray(),
                ),
            ),
        )
        val pnMeta = LxmaUriCodec.decodePropagationAnnounceAppData(pnValid)
        assertTrue(pnMeta.isSpec132Valid)
        assertEquals("SAKEMARE PN", pnMeta.displayName)
        assertEquals("lxmd", pnMeta.implName)
        assertEquals("1.3.2", pnMeta.version)

        // Missing PN_META_IMPL_NAME must fail isSpec132Valid
        val pnInvalid = MinimalMsgPack.pack(
            listOf<Any?>(
                false,
                1_750_000_000L,
                true,
                256L,
                1024L,
                listOf(16L, 3L, 18L),
                mapOf<Any?, Any?>(LxmaUriCodec.PN_META_NAME to "No Impl".toByteArray()),
            ),
        )
        assertFalse(LxmaUriCodec.decodePropagationAnnounceAppData(pnInvalid).isSpec132Valid)
    }

    @Test
    fun propagationSyncClientRequestsPathBeforeRetryLink() = runBlocking {
        val transport = RnsTransport()
        val captureIf = CapturingInterface("tcp_pn")
        transport.registerInterface(captureIf)
        val selfId = RnsIdentity.generate()
        val pnId = RnsIdentity.generate()
        val pnDest = RnsDestination.destinationHash(pnId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
        transport.pathTable.rememberIdentity(pnDest, pnId)
        transport.pathTable.updatePath(pnDest, nextHop = RelaisCryptoPrimitives.randomBytes(16), hops = 2, interfaceId = captureIf.id)

        val router = LxmfRouter(transport, selfId, "Sync Client")
        val client = PropagationSyncClient(router)
        val outcome = client.syncMessages(pnDest, linkTimeoutMs = 400L)
        assertFalse(outcome.success)
        val sentPathReq = captureIf.sentPackets.any {
            it.destinationType == RnsConstants.DEST_PLAIN &&
                it.destinationHash.contentEquals(RnsTransport.PATH_REQUEST_DEST_HASH) &&
                it.data.size >= 16 &&
                it.data.copyOfRange(0, 16).contentEquals(pnDest)
        }
        assertTrue("PropagationSyncClient must call requestPath after invalidatePath", sentPathReq)
        transport.shutdown()
    }

    @Test
    fun lxst062StreamProfilesFallbackAndTelephonyPathResponse() = runBlocking {
        assertEquals(LxstCallProfile.SHQ, LxstCallProfile.fallbackForUnsupportedId(LxstConstants.PROFILE_STREAM_BALANCED))
        assertEquals(LxstCallProfile.SHQ, LxstCallProfile.fallbackForUnsupportedId(LxstConstants.PROFILE_STREAM_HIGH))
        assertEquals(LxstCallProfile.LL, LxstCallProfile.fallbackForUnsupportedId(LxstConstants.PROFILE_LATENCY_ULTRA_LOW))

        val transport = RnsTransport()
        val captureIf = CapturingInterface("tcp_voice")
        transport.registerInterface(captureIf)
        val id = RnsIdentity.generate()
        val engine = LxstCallEngine(transport, id) { true }
        transport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = engine.telephonyDestHash,
                identity = id,
                onData = {},
                onPathRequest = { ifaceId -> engine.handleLocalPathRequest(ifaceId) },
            ),
        )

        val tag = RelaisCryptoPrimitives.randomBytes(16)
        val reqData = engine.telephonyDestHash + tag
        val reqPkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_PLAIN,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = RnsTransport.PATH_REQUEST_DEST_HASH,
            context = RnsConstants.CONTEXT_NONE,
            data = reqData,
        ).pack()
        transport.handleRawInbound(reqPkt, captureIf.id)
        withTimeout(2_000L) {
            while (captureIf.sentPackets.isEmpty()) kotlinx.coroutines.delay(20L)
        }
        val ann = captureIf.sentPackets.firstOrNull { it.packetType == RnsConstants.PKT_ANNOUNCE }
        assertNotNull(ann)
        assertEquals(RnsConstants.CONTEXT_PATH_RESPONSE, ann!!.context)

        // Cached path failure on dialer must invalidate path, issue PATH_REQUEST, and retry LINKREQUEST
        val peerId = RnsIdentity.generate()
        val peerTelephony = RnsDestination.destinationHash(peerId, LxstConstants.APP_NAME, LxstConstants.ASPECT_TELEPHONY)
        transport.pathTable.rememberIdentity(peerTelephony, peerId)
        transport.pathTable.updatePath(peerTelephony, nextHop = RelaisCryptoPrimitives.randomBytes(16), hops = 2, interfaceId = captureIf.id)
        captureIf.sentPackets.clear()

        engine.startOutboundCall(peerTelephony, peerId, establishTimeoutMs = 300L)
        val pathReqIssued = captureIf.sentPackets.any {
            it.destinationType == RnsConstants.DEST_PLAIN &&
                it.destinationHash.contentEquals(RnsTransport.PATH_REQUEST_DEST_HASH)
        }
        val linkReqCount = captureIf.sentPackets.count { it.packetType == RnsConstants.PKT_LINKREQUEST }
        assertTrue("Dialer must request path after cached link failure", pathReqIssued)
        assertEquals("Dialer must attempt initial + retry LINKREQUEST", 2, linkReqCount)
        transport.shutdown()
    }
}
