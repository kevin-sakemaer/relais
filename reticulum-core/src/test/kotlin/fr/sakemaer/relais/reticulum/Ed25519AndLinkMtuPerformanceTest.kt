package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.Ed25519
import fr.sakemaer.relais.reticulum.crypto.Ed25519JcaAccelerator
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.HdlcFramer
import fr.sakemaer.relais.reticulum.interfaces.RnsIfacCodec
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsLinkWireCodec
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsResourceSender
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class Ed25519AndLinkMtuPerformanceTest {

    private class TestCable(
        override val id: String,
        override val kind: RnsInterface.Kind,
        override val hwMtu: Int,
    ) : RnsInterface {
        override val name: String = id
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = false; private set
        override var txBytes: Long = 0L; private set
        override var rxBytes: Long = 0L; private set
        private val inbound = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
        override val incomingFrames: Flow<ByteArray> = inbound.asSharedFlow()
        var peer: TestCable? = null

        override suspend fun start() { isOnline = true }
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            val target = peer ?: return false
            if (!target.isOnline) return false
            txBytes += frame.size
            target.rxBytes += frame.size
            return target.inbound.tryEmit(frame.copyOf())
        }
    }

    @Test
    fun ed25519JcaAcceleratorMatchesRfc8032RejectsNonCanonicalAndWipesPreparedSigner() {
        assertTrue(Ed25519JcaAccelerator.isAvailable)

        val seed = RelaisCryptoPrimitives.hexToBytes("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
        val pub = RelaisCryptoPrimitives.hexToBytes("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
        val expected = RelaisCryptoPrimitives.hexToBytes(
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
        )

        val signer = Ed25519.prepareSigner(seed)
        val sig = signer.sign(ByteArray(0))
        assertArrayEquals(expected, sig)
        assertArrayEquals(expected, Ed25519.sign(seed, ByteArray(0)))
        assertTrue(Ed25519.verify(pub, ByteArray(0), sig))

        val nonCanonical = sig.copyOf().apply { for (i in 32 until 64) this[i] = 0xFF.toByte() }
        assertFalse(Ed25519.isCanonicalS(nonCanonical))
        assertFalse(Ed25519.verify(pub, ByteArray(0), nonCanonical))

        val id = RnsIdentity.generate()
        val msg = "ifac-fast-path".toByteArray()
        val idSig = id.sign(msg)
        assertTrue(id.verify(msg, idSig))
        assertFalse(id.verify(msg, nonCanonical))
        signer.wipe()
        id.wipe()
    }

    @Test
    fun ifacAndHdlcRoundTripWith16KbFrame() {
        val codec = RnsIfacCodec.fromCredentials("SAKEMAER_TEST", "secret-pass")!!
        val raw = ByteArray(16_384) { ((it * 29 + 0x7E) and 0xFF).toByte() }
        raw[0] = 0x00 // normal HEADER_1 unmasked flags
        val sealed = codec.maskOutgoing(raw)
        val framed = HdlcFramer.frame(sealed)
        val decodedFrames = HdlcFramer.StreamDecoder(maxFrameBytes = 32_768).feed(framed)
        assertEquals(1, decodedFrames.size)
        val unsealed = codec.unmaskAndVerifyIncoming(decodedFrames.single())
        assertNotNull(unsealed)
        assertArrayEquals(raw, unsealed)
        codec.wipe()
    }

    @Test
    fun tcpLinkNegotiates16KbMtuAndTransfersSplitResourceWithFewParts() = runBlocking {
        val alice = RnsTransport()
        val bob = RnsTransport()
        val bobId = RnsIdentity.generate()
        val bobDest = RnsDestination.destinationHash(bobId, "relais", "mtu")
        val cableA = TestCable("tcp-a", RnsInterface.Kind.TCP_CLIENT, hwMtu = RnsConstants.MAX_LINK_MTU)
        val cableB = TestCable("tcp-b", RnsInterface.Kind.TCP_CLIENT, hwMtu = RnsConstants.MAX_LINK_MTU)
        cableA.peer = cableB; cableB.peer = cableA
        cableA.start(); cableB.start()
        alice.registerInterface(cableA)
        bob.registerInterface(cableB)

        val received = CompletableDeferred<ByteArray>()
        val responderLinkRef = AtomicReference<RnsLink?>()
        bob.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = bobDest,
                identity = bobId,
                onData = {},
                onLinkRequest = { pkt, ifaceId ->
                    RnsLink.acceptInbound(bob, pkt, bobId, ifaceId) { link ->
                        responderLinkRef.set(link)
                        val receiver = RnsResourceReceiver(link) { _, data -> received.complete(data) }
                        link.onResourcePacket = { ctx, payload -> receiver.handlePacket(ctx, payload) }
                    }
                },
            ),
        )
        alice.pathTable.rememberIdentity(bobDest, bobId)
        alice.pathTable.updatePath(bobDest, null, 2, cableA.id)

        val link = RnsLink.createOutbound(alice, bobDest, bobId, preferredInterfaceId = cableA.id)
        try {
            assertTrue(link.establish(5_000L))
            assertEquals(16_384, link.mtu)
            assertEquals(16_348, link.resourceSdu)
            assertEquals(16_303, link.mdu)
            assertEquals(16_384, responderLinkRef.get()?.mtu)

            val payload = ByteArray(2_500_000) { ((it * 13 + 7) and 0xFF).toByte() }
            val firstSeg = ByteArray(1_048_575) { payload[it] }
            assertTrue(RnsResourceSender(link, firstSeg).parts.size <= 70)

            assertTrue(RnsResourceSender.sendAll(link, payload, timeoutMs = 15_000L))
            val rxBytes = withTimeout(5_000L) { received.await() }
            assertArrayEquals(payload, rxBytes)
        } finally {
            link.close()
            alice.shutdown()
            bob.shutdown()
        }
    }

    @Test
    fun linkMtuClampsToResponderAndAutoLanInterfacesAndPreservesLinkId() = runBlocking {
        // clampLinkRequestMtu preserves linkId computation
        val xKp = fr.sakemaer.relais.core.crypto.X25519Curve.generateKeyPair()
        val edKp = Ed25519.generateKeyPair()
        val fullReq = RnsPacket(
            destinationHash = ByteArray(16) { 5 },
            packetType = RnsConstants.PKT_LINKREQUEST,
            data = RnsLinkWireCodec.buildLinkRequestPayload(xKp.publicKey, edKp.publicKey, RnsConstants.MAX_LINK_MTU),
        )
        val clampedLan = RnsLinkWireCodec.clampLinkRequestMtu(fullReq, RnsConstants.AUTO_LAN_HW_MTU)
        assertArrayEquals(RnsLink.computeLinkIdFromRequest(fullReq), RnsLink.computeLinkIdFromRequest(clampedLan))
        assertEquals(1_196, RnsLinkWireCodec.decodeSignalling(clampedLan.data.copyOfRange(64, 67))?.first)

        // Responder with 500-byte MTU clamps a 16 KB TCP initiator cleanly
        val a = RnsTransport()
        val b = RnsTransport()
        val bId = RnsIdentity.generate()
        val bDest = RnsDestination.destinationHash(bId, "relais", "clamp")
        val cA = TestCable("tcp", RnsInterface.Kind.TCP_CLIENT, hwMtu = RnsConstants.MAX_LINK_MTU)
        val cB = TestCable("slow", RnsInterface.Kind.IN_MEMORY, hwMtu = RnsConstants.MTU)
        cA.peer = cB; cB.peer = cA
        cA.start(); cB.start()
        a.registerInterface(cA); b.registerInterface(cB)
        b.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = bDest,
                identity = bId,
                onData = {},
                onLinkRequest = { pkt, ifaceId -> RnsLink.acceptInbound(b, pkt, bId, ifaceId) },
            ),
        )
        a.pathTable.updatePath(bDest, null, 1, cA.id)
        val link = RnsLink.createOutbound(a, bDest, bId, preferredInterfaceId = cA.id)
        try {
            assertTrue(link.establish(5_000L))
            assertEquals(RnsConstants.MTU, link.mtu)
            assertEquals(464, link.resourceSdu)
        } finally {
            link.close()
            a.shutdown()
            b.shutdown()
        }

        // AUTO_LAN (1196 B) negotiates 1196 MTU -> 1160 resource SDU
        val lanA = RnsTransport()
        val lanB = RnsTransport()
        val lanBId = RnsIdentity.generate()
        val lanBDest = RnsDestination.destinationHash(lanBId, "relais", "lan")
        val lA = TestCable("auto_lan", RnsInterface.Kind.AUTO_LAN, hwMtu = RnsConstants.AUTO_LAN_HW_MTU)
        val lB = TestCable("auto_lan", RnsInterface.Kind.AUTO_LAN, hwMtu = RnsConstants.AUTO_LAN_HW_MTU)
        lA.peer = lB; lB.peer = lA
        lA.start(); lB.start()
        lanA.registerInterface(lA); lanB.registerInterface(lB)
        lanB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = lanBDest,
                identity = lanBId,
                onData = {},
                onLinkRequest = { pkt, ifaceId -> RnsLink.acceptInbound(lanB, pkt, lanBId, ifaceId) },
            ),
        )
        lanA.pathTable.updatePath(lanBDest, null, 1, lA.id)
        val lanLink = RnsLink.createOutbound(lanA, lanBDest, lanBId, preferredInterfaceId = lA.id)
        try {
            assertTrue(lanLink.establish(5_000L))
            assertEquals(1_196, lanLink.mtu)
            assertEquals(1_160, lanLink.resourceSdu)
        } finally {
            lanLink.close()
            lanA.shutdown()
            lanB.shutdown()
        }
    }
}
