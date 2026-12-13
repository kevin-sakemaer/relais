package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.AutoInterfaceCodec
import fr.sakemaer.relais.reticulum.interfaces.BleFragmentationCodec
import fr.sakemaer.relais.reticulum.interfaces.HdlcFramer
import fr.sakemaer.relais.reticulum.interfaces.KissFramer
import fr.sakemaer.relais.reticulum.interfaces.RNodeProtocol
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfStamp
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsResourceSender
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class ReticulumProtocolAndLxmfTest {

    private class InMemoryCableInterface(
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

        lateinit var peer: InMemoryCableInterface

        override suspend fun start() { online.set(true) }
        override suspend fun stop() { online.set(false) }

        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            peer.rxBytes += frame.size
            peer._incoming.tryEmit(frame.copyOf())
            return true
        }
    }

    private fun linkedCablePair(prefix: String = "cable"): Pair<InMemoryCableInterface, InMemoryCableInterface> {
        val a = InMemoryCableInterface("$prefix-a")
        val b = InMemoryCableInterface("$prefix-b")
        a.peer = b
        b.peer = a
        return a to b
    }

    @Test
    fun announce_roundTripAndTamperRejection() {
        val id = RnsIdentity.generate()
        val (_, ratchetPub) = RnsIdentity.computeRatchetKeyPair()
        val appData = LxmaUriCodec.encodeAnnounceAppData("Alpine Node", stampCost = 8)
        val pkt = RnsDestination.buildAnnouncePacket(
            identity = id,
            appName = "lxmf",
            "delivery",
            appData = appData,
            ratchetPublic32 = ratchetPub,
        )
        val raw = pkt.pack()
        val unpacked = RnsPacket.unpack(raw)!!
        val info = RnsDestination.parseAndVerifyAnnounce(unpacked)
        assertNotNull(info)
        assertEquals(id.hexHash, info!!.identityHashHex)
        assertArrayEquals(ratchetPub, info.ratchetPublicKey)
        val meta = LxmaUriCodec.decodeAnnounceAppData(info.appData)
        assertEquals("Alpine Node", meta.displayName)
        assertEquals(8, meta.stampCost)

        // Flip 1 byte in appData -> Ed25519 verification must fail
        val tampered = raw.copyOf().also { it[raw.size - 1] = (it[raw.size - 1].toInt() xor 0x01).toByte() }
        assertNull(RnsDestination.parseAndVerifyAnnounce(RnsPacket.unpack(tampered)!!))
    }

    @Test
    fun rnsLink_handshakeIdentifyRequestAndResourceTransfer() = runBlocking {
        val (ifaceA, ifaceB) = linkedCablePair()
        val tA = RnsTransport()
        val tB = RnsTransport()
        tA.registerInterface(ifaceA)
        tB.registerInterface(ifaceB)

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, "nomadnetwork", "node")

        val receivedResource = CompletableDeferred<ByteArray>()
        val identifiedPeer = CompletableDeferred<RnsIdentity>()

        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    val inboundLink = RnsLink.acceptInbound(tB, reqPkt, idB, ifaceId)
                    val receiver = RnsResourceReceiver(inboundLink) { _, data ->
                        receivedResource.complete(data)
                    }
                    inboundLink.onRemoteIdentified = { peerId -> identifiedPeer.complete(peerId) }
                    inboundLink.onRequest = { _, _, reqData ->
                        "ECHO:${String(reqData as ByteArray, Charsets.UTF_8)}"
                    }
                    inboundLink.onResourcePacket = { ctx, plain -> receiver.handlePacket(ctx, plain) }
                },
            ),
        )

        // Announce B so A learns B's identity & path
        val waitAnnounceA = async(start = CoroutineStart.UNDISPATCHED) { tA.announces.first() }
        tB.sendPacket(RnsDestination.buildAnnouncePacket(idB, "nomadnetwork", "node"))
        withTimeout(3_000L) { waitAnnounceA.await() }

        val link = RnsLink.createOutbound(tA, destB, idB)
        assertTrue(link.establish(timeoutMs = 5_000L))
        assertEquals(RnsLink.State.ACTIVE, link.state)

        assertTrue(link.identify(idA))
        assertEquals(idA.hexHash, withTimeout(3_000L) { identifiedPeer.await() }.hexHash)

        val resp = link.request("/page/index.mu", "hello".toByteArray(Charsets.UTF_8), timeoutMs = 5_000L)
        assertEquals("ECHO:hello", resp)

        // Transfer multi-part Resource > MTU
        val bigPayload = ByteArray(1450) { (it % 251).toByte() }
        assertTrue(RnsResourceSender(link, bigPayload, partSize = 350).send(timeoutMs = 8_000L))
        assertArrayEquals(bigPayload, withTimeout(5_000L) { receivedResource.await() })

        link.close()
        tA.shutdown()
        tB.shutdown()
    }

    @Test
    fun lxmfRouter_andSidebandTelemetryCodec_endToEnd() = runBlocking {
        val (ifaceA, ifaceB) = linkedCablePair()
        val tA = RnsTransport()
        val tB = RnsTransport()
        tA.registerInterface(ifaceA)
        tB.registerInterface(ifaceB)

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val routerA = LxmfRouter(tA, idA, "Alice")
        val routerB = LxmfRouter(tB, idB, "Bob")
        routerA.start()
        routerB.start()

        // Mutual announce discovery
        val waitAnnA = async(start = CoroutineStart.UNDISPATCHED) { tA.announces.first() }
        val waitAnnB = async(start = CoroutineStart.UNDISPATCHED) { tB.announces.first() }
        assertTrue(routerA.announce())
        assertTrue(routerB.announce())
        withTimeout(3_000L) { waitAnnA.await() }
        withTimeout(3_000L) { waitAnnB.await() }

        val loc = LxmfTelemetryCodec.LocationTelemetry(
            latitude = 45.832622,
            longitude = 6.865175,
            altitudeM = 4808.5,
            speedMps = 1.45,
            bearingDeg = 123.4,
            accuracyM = 4.2,
            fixTimestampSec = 1765296000L,
            batteryPercent = 82,
            batteryCharging = false,
        )
        val telemetryBlob = LxmfTelemetryCodec.encodeTelemetryField(loc)

        val waitMsgB = async(start = CoroutineStart.UNDISPATCHED) { routerB.inboundMessages.first() }
        val res = routerA.sendMessage(
            destinationHash16 = routerB.deliveryDestHash,
            title = "Position",
            content = "Summit check-in",
            fields = mapOf(LxmfConstants.FIELD_TELEMETRY to telemetryBlob),
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, res.outcome)

        val rxMsg = withTimeout(3_000L) { waitMsgB.await() }
        assertTrue(rxMsg.signatureValid)
        assertEquals("Summit check-in", rxMsg.content)
        assertEquals(routerA.deliveryDestHex, rxMsg.sourceHex)

        val decodedStream = LxmfTelemetryCodec.decodeTelemetryFromFields(rxMsg.fields)
        assertEquals(1, decodedStream.size)
        val rxLoc = decodedStream[0].telemetry
        assertEquals(45.832622, rxLoc.latitude, 1e-6)
        assertEquals(6.865175, rxLoc.longitude, 1e-6)
        assertEquals(4808.5, rxLoc.altitudeM, 0.02)
        assertEquals(1.45, rxLoc.speedMps, 0.02)
        assertEquals(123.4, rxLoc.bearingDeg, 0.02)
        assertEquals(4.2, rxLoc.accuracyM, 0.02)
        assertEquals(82, rxLoc.batteryPercent)
        assertEquals(false, rxLoc.batteryCharging)

        // Direct large message (> MTU) triggers Resource over Link
        val waitLongA = async(start = CoroutineStart.UNDISPATCHED) { routerA.inboundMessages.first() }
        val longText = "Relais-" + "X".repeat(900)
        val directRes = routerB.sendMessage(
            destinationHash16 = routerA.deliveryDestHash,
            content = longText,
            preferDirectLink = true,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, directRes.outcome)
        val rxLong = withTimeout(5_000L) { waitLongA.await() }
        assertTrue(rxLong.signatureValid)
        assertEquals(longText, rxLong.content)

        tA.shutdown()
        tB.shutdown()
    }

    @Test
    fun lxmfStamp_andUriCodec_workCorrectly() = runBlocking {
        val msgId = RelaisCryptoPrimitives.sha256("test-lxm".toByteArray())
        val stamp = LxmfStamp.generateStamp(msgId, targetCost = 4, expandRounds = 16)
        assertNotNull(stamp)
        val wb = LxmfStamp.generateWorkblock(msgId, expandRounds = 16)
        assertTrue(LxmfStamp.isStampValid(stamp!!, targetCost = 4, workblock = wb))

        val uri = LxmaUriCodec.formatUri("0123456789abcdef0123456789abcdef", "Jean")
        val parsed = LxmaUriCodec.parseUriOrHex(uri)
        assertNotNull(parsed)
        assertEquals("0123456789abcdef0123456789abcdef", parsed!!.destHashHex)
        assertEquals("Jean", parsed.displayName)
    }

    @Test
    fun framers_rnode_autoInterface_andBleFragmentation() = runBlocking {
        // HDLC
        val payload = byteArrayOf(0x7E, 0x01, 0x7D, 0x20, 0xFF.toByte())
        val framed = HdlcFramer.frame(payload)
        val dec = HdlcFramer.StreamDecoder()
        val out = dec.feed(framed)
        assertEquals(1, out.size)
        assertArrayEquals(payload, out[0])

        // KISS + RNodeProtocol
        val txWritten = ArrayList<ByteArray>()
        val rnode = RNodeProtocol(
            id = "rnode-test",
            name = "RNode LoRa",
            kind = RnsInterface.Kind.RNODE_BT,
            rawWriter = { bytes -> txWritten.add(bytes); true },
        )
        rnode.start()
        assertTrue(rnode.isOnline)
        assertTrue(txWritten.size >= 7)

        // Simulate firmware responses + incoming radio packet
        rnode.feedRawSerialBytes(KissFramer.encode(RNodeProtocol.CMD_DETECT, byteArrayOf(RNodeProtocol.DETECT_RESP.toByte())))
        rnode.feedRawSerialBytes(KissFramer.encode(RNodeProtocol.CMD_FW_VERSION, byteArrayOf(1, 74)))
        rnode.feedRawSerialBytes(KissFramer.encode(RNodeProtocol.CMD_STAT_RSSI, byteArrayOf(70))) // 70 - 157 = -87 dBm
        rnode.feedRawSerialBytes(KissFramer.encode(RNodeProtocol.CMD_STAT_SNR, byteArrayOf(24)))   // +6.0 dB
        assertTrue(rnode.telemetry.detected)
        assertEquals("1.74", rnode.telemetry.firmwareVersion)
        assertEquals(-87, rnode.telemetry.lastRssiDbm)
        assertEquals(6.0f, rnode.telemetry.lastSnrDb)

        // AutoInterface IPv6 multicast derivation, RFC 5952 compression & token
        val mcast = AutoInterfaceCodec.deriveMulticastGroupAddress("reticulum")
        assertTrue(mcast.startsWith("ff12:0:"))
        assertEquals(
            "fe80::342c:67ff:fe49:a8b",
            AutoInterfaceCodec.normalizeLinkLocalIpv6("fe80:0:0:0:342c:67ff:fe49:a8b%wlan0"),
        )
        val expandedTok = AutoInterfaceCodec.computeDiscoveryToken("reticulum", "fe80:0:0:0:342c:67ff:fe49:a8b%wlan0")
        assertEquals(
            "6cf556f8c3777ec5c6b82ed51cb6656616ca02ca8131e2b61cad13bcc75cc359",
            RelaisCryptoPrimitives.toHexLower(expandedTok),
        )
        val tok = AutoInterfaceCodec.computeDiscoveryToken("reticulum", "fe80::1234%wlan0")
        assertTrue(AutoInterfaceCodec.verifyDiscoveryToken("reticulum", "fe80::1234", tok))
        assertTrue(AutoInterfaceCodec.verifyDiscoveryToken("reticulum", "fe80:0:0:0:0:0:0:1234", tok))
        assertFalse(AutoInterfaceCodec.verifyDiscoveryToken("other", "fe80::1234", tok))
        assertTrue(AutoInterfaceCodec.isEligibleLanInterfaceName("wlan0"))
        assertTrue(AutoInterfaceCodec.isEligibleLanInterfaceName("eth0"))
        assertTrue(AutoInterfaceCodec.isEligibleLanInterfaceName("en0"))
        assertFalse(AutoInterfaceCodec.isEligibleLanInterfaceName("rmnet_data0"))
        assertFalse(AutoInterfaceCodec.isEligibleLanInterfaceName("r_rmnet_data0"))
        assertFalse(AutoInterfaceCodec.isEligibleLanInterfaceName("tun0"))
        assertFalse(AutoInterfaceCodec.isEligibleLanInterfaceName("tun1"))
        assertFalse(AutoInterfaceCodec.isEligibleLanInterfaceName("wg0"))
        assertFalse(AutoInterfaceCodec.isEligibleLanInterfaceName("dummy0"))
        assertFalse(AutoInterfaceCodec.isEligibleLanInterfaceName("lo"))
        assertFalse(AutoInterfaceCodec.isEligibleLanInterfaceName("p2p0"))

        // BLE fragmentation & reassembly across small 23-byte ATT MTU
        val blePacket = ByteArray(180) { (it * 3).toByte() }
        val frags = BleFragmentationCodec.fragment(blePacket, mtu = 23, sequence = 42)
        assertTrue(frags.size > 5)
        val reassembler = BleFragmentationCodec.Reassembler()
        var reassembled: ByteArray? = null
        for (f in frags) {
            reassembled = reassembler.feed("AA:BB:CC:DD:EE:FF", f)
        }
        assertArrayEquals(blePacket, reassembled)
    }

    @Test
    fun transport_broadcastsAnnounceAcrossAllInterfacesEvenWithCachedPath() = runBlocking {
        val (lanSide, lanPeer) = linkedCablePair("lan")
        val (tcpSide, tcpPeer) = linkedCablePair("tcp")
        val transport = RnsTransport()
        transport.registerInterface(lanSide)
        transport.registerInterface(tcpSide)

        val peerId = RnsIdentity.generate()
        val annPkt = RnsDestination.buildAnnouncePacket(peerId, "lxmf", "delivery")
        // Seed path table pointing only to tcp-side interface
        transport.pathTable.updatePath(
            destHash = annPkt.destinationHash,
            nextHop = null,
            hops = 1,
            interfaceId = tcpSide.id,
        )

        val waitLan = async(start = CoroutineStart.UNDISPATCHED) { lanPeer.incomingFrames.first() }
        val waitTcp = async(start = CoroutineStart.UNDISPATCHED) { tcpPeer.incomingFrames.first() }

        assertTrue(transport.sendPacket(annPkt))
        assertArrayEquals(annPkt.pack(), withTimeout(2_000L) { waitLan.await() })
        assertArrayEquals(annPkt.pack(), withTimeout(2_000L) { waitTcp.await() })

        transport.shutdown()
    }

    @Test
    fun resourceTransfer_multiSegmentHmu_largePayloadAndLxmfAttachments() = runBlocking {
        val (ifaceA, ifaceB) = linkedCablePair("res")
        val tA = RnsTransport().apply { registerInterface(ifaceA) }
        val tB = RnsTransport().apply { registerInterface(ifaceB) }
        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, "nomadnetwork", "node")

        val receivedRaw = CompletableDeferred<ByteArray>()
        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifId ->
                    RnsLink.acceptInbound(tB, reqPkt, idB, ifId) { link ->
                        val rr = RnsResourceReceiver(link) { _, data -> receivedRaw.complete(data) }
                        link.onResourcePacket = { ctx, payload -> rr.handlePacket(ctx, payload) }
                    }
                },
            ),
        )
        tA.pathTable.rememberIdentity(destB, idB)

        // 1. 95 KB payload (> 200 parts, 3 HMU segments) over official Resource + HMU + unencrypted parts + PKT_PROOF
        val largePayload = ByteArray(95_000) { ((it * 31) xor (it ushr 8)).toByte() }
        val link = RnsLink.createOutbound(tA, destB, idB)
        assertTrue(link.establish(timeoutMs = 5_000L))
        val sender = RnsResourceSender(link, largePayload)
        assertTrue("Expected > 74 parts for HMU test, got ${sender.parts.size}", sender.parts.size > 150)
        assertTrue(sender.send(timeoutMs = 15_000L))
        assertArrayEquals(largePayload, withTimeout(5_000L) { receivedRaw.await() })
        link.close()

        // 2. Large LXMF File (65 KB) & Audio (40 KB) attachments via LxmfRouter
        val routerA = LxmfRouter(tA, idA, "Alice").apply { start() }
        val routerB = LxmfRouter(tB, idB, "Bob").apply { start() }
        tA.pathTable.rememberIdentity(routerB.deliveryDestHash, idB)
        tB.pathTable.rememberIdentity(routerA.deliveryDestHash, idA)

        val fileBytes = ByteArray(65_000) { (it * 13).toByte() }
        val waitFile = async(start = CoroutineStart.UNDISPATCHED) { routerB.inboundMessages.first() }
        val fileRes = routerA.sendMessage(
            destinationHash16 = routerB.deliveryDestHash,
            fields = LxmfAttachmentsCodec.encodeFields(
                files = listOf(LxmfAttachmentsCodec.FileAttachment("track.gpx", fileBytes)),
            ),
            recipientIdentityHint = idB,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, fileRes.outcome)
        val rxFileMsg = withTimeout(10_000L) { waitFile.await() }
        val decFile = LxmfAttachmentsCodec.decodeFields(rxFileMsg.fields)
        assertEquals(1, decFile.files.size)
        assertEquals("track.gpx", decFile.files[0].fileName)
        assertArrayEquals(fileBytes, decFile.files[0].bytes)

        val audioBytes = ByteArray(40_000) { (it * 7).toByte() }
        val waitAudio = async(start = CoroutineStart.UNDISPATCHED) { routerB.inboundMessages.first() }
        val audioRes = routerA.sendMessage(
            destinationHash16 = routerB.deliveryDestHash,
            fields = LxmfAttachmentsCodec.encodeFields(
                audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, audioBytes),
            ),
            recipientIdentityHint = idB,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, audioRes.outcome)
        val rxAudioMsg = withTimeout(10_000L) { waitAudio.await() }
        val decAudio = LxmfAttachmentsCodec.decodeFields(rxAudioMsg.fields)
        assertNotNull(decAudio.audio)
        assertEquals(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, decAudio.audio!!.mode)
        assertArrayEquals(audioBytes, decAudio.audio!!.bytes)

        tA.shutdown()
        tB.shutdown()
    }
}
