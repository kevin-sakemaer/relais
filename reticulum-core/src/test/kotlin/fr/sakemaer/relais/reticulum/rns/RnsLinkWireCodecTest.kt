package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.X25519Curve
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RnsLinkWireCodecTest {

    @Test
    fun buildLinkRequestPayload_encodesX25519Ed25519AndSignallingBytes() {
        val xPub = ByteArray(32) { (it + 1).toByte() }
        val edPub = ByteArray(32) { (it + 40).toByte() }
        val payload = RnsLinkWireCodec.buildLinkRequestPayload(xPub, edPub, RnsConstants.MTU)

        assertEquals(67, payload.size)
        assertArrayEquals(xPub, payload.copyOfRange(0, 32))
        assertArrayEquals(edPub, payload.copyOfRange(32, 64))
        assertArrayEquals(RnsLinkWireCodec.encodeSignallingBytes(RnsConstants.MTU), payload.copyOfRange(64, 67))
    }

    @Test
    fun identifyPayload_roundTripsAndRejectsTamperedOrWrongLinkId() {
        val identity = RnsIdentity.generate()
        val linkId = ByteArray(16) { (it * 3 + 7).toByte() }
        val encoded = RnsLinkWireCodec.buildIdentifyPayload(linkId, identity)

        assertEquals(128, encoded.size)
        val verified = RnsLinkWireCodec.verifyIdentifyPayload(linkId, encoded)
        assertNotNull(verified)
        assertArrayEquals(identity.identityHash, verified!!.identityHash)

        val wrongLinkId = ByteArray(16) { 0x55.toByte() }
        assertNull(RnsLinkWireCodec.verifyIdentifyPayload(wrongLinkId, encoded))

        val tampered = encoded.copyOf().apply { this[100] = (this[100].toInt() xor 0xFF).toByte() }
        assertNull(RnsLinkWireCodec.verifyIdentifyPayload(linkId, tampered))
        assertNull(RnsLinkWireCodec.verifyIdentifyPayload(linkId, ByteArray(127)))
    }

    @Test
    fun deriveSessionKey64_producesSymmetric64ByteKeys() {
        val alice = X25519Curve.generateKeyPair()
        val bob = X25519Curve.generateKeyPair()
        val linkId = ByteArray(16) { (it + 11).toByte() }

        val keyAlice = RnsLinkWireCodec.deriveSessionKey64(alice.privateKey, bob.publicKey, linkId)
        val keyBob = RnsLinkWireCodec.deriveSessionKey64(bob.privateKey, alice.publicKey, linkId)

        assertNotNull(keyAlice)
        assertNotNull(keyBob)
        assertEquals(64, keyAlice!!.size)
        assertArrayEquals(keyAlice, keyBob)
        assertNull(RnsLinkWireCodec.deriveSessionKey64(alice.privateKey, ByteArray(32), linkId))
    }

    @Test
    fun channelEnvelope_roundTripsAndRejectsTruncatedFrames() {
        val body = "telemetry-ping".encodeToByteArray()
        val wire = RnsLinkWireCodec.encodeChannelEnvelope(msgType = 0x1234, sequence = 42, payload = body)
        val decoded = RnsLinkWireCodec.decodeChannelEnvelope(wire)

        assertNotNull(decoded)
        assertEquals(0x1234, decoded!!.msgType)
        assertEquals(42, decoded.sequence)
        assertArrayEquals(body, decoded.payload)

        assertNull(RnsLinkWireCodec.decodeChannelEnvelope(ByteArray(5)))
        assertNull(RnsLinkWireCodec.decodeChannelEnvelope(wire.copyOfRange(0, wire.size - 1)))
    }

    @Test
    fun computeInitiatorKeepaliveSleepMs_clampsAtMinFourSeconds() {
        assertEquals(4_000L, RnsLinkWireCodec.computeInitiatorKeepaliveSleepMs(0.01))
        assertTrue(RnsLinkWireCodec.computeInitiatorKeepaliveSleepMs(0.5) >= 90_000L)
    }
}
