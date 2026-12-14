package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.crypto.X25519Curve
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import java.nio.ByteBuffer

/**
 * Pure wire-format codecs and cryptographic derivation helpers for [RnsLink].
 */
internal object RnsLinkWireCodec {

    fun encodeSignallingBytes(mtu: Int, mode: Int = RnsConstants.LINK_MODE_AES256_CBC): ByteArray =
        ByteArray(RnsConstants.LINK_SIGNAL_BYTES).also {
            val val24 = ((mode and 0x07) shl 21) or (mtu and 0x1FFFFF)
            it[0] = ((val24 ushr 16) and 0xFF).toByte()
            it[1] = ((val24 ushr 8) and 0xFF).toByte()
            it[2] = (val24 and 0xFF).toByte()
        }

    fun decodeSignalling(signalling: ByteArray): Pair<Int, Int>? {
        if (signalling.size != RnsConstants.LINK_SIGNAL_BYTES) return null
        val b0 = signalling[0].toInt() and 0xFF
        val b1 = signalling[1].toInt() and 0xFF
        val b2 = signalling[2].toInt() and 0xFF
        val val24 = (b0 shl 16) or (b1 shl 8) or b2
        val mtu = val24 and 0x1FFFFF
        val mode = (b0 and 0xE0) ushr 5
        return mtu to mode
    }

    fun clampLinkRequestMtu(packet: RnsPacket, maxMtu: Int): RnsPacket {
        if (packet.packetType != RnsConstants.PKT_LINKREQUEST ||
            packet.data.size != RnsConstants.LINK_ECPUBSIZE + RnsConstants.LINK_SIGNAL_BYTES
        ) return packet
        val (reqMtu, reqMode) = decodeSignalling(
            packet.data.copyOfRange(RnsConstants.LINK_ECPUBSIZE, packet.data.size),
        ) ?: return packet
        val targetMtu = maxMtu.coerceAtLeast(RnsConstants.MTU)
        if (reqMtu <= targetMtu) return packet
        val updated = packet.data.copyOf()
        System.arraycopy(encodeSignallingBytes(targetMtu, reqMode), 0, updated, RnsConstants.LINK_ECPUBSIZE, RnsConstants.LINK_SIGNAL_BYTES)
        return packet.copy(data = updated)
    }

    fun buildLinkRequestPayload(
        x25519Pub: ByteArray,
        ed25519Pub: ByteArray,
        mtu: Int,
    ): ByteArray {
        val sigBytes = encodeSignallingBytes(mtu)
        return ByteArray(64 + sigBytes.size).apply {
            System.arraycopy(x25519Pub, 0, this, 0, 32)
            System.arraycopy(ed25519Pub, 0, this, 32, 32)
            System.arraycopy(sigBytes, 0, this, 64, sigBytes.size)
        }
    }

    fun buildProofSignedData(
        linkId: ByteArray,
        respX25519Pub: ByteArray,
        respEd25519Pub: ByteArray,
        signalling: ByteArray,
    ): ByteArray = ByteArray(16 + 32 + 32 + signalling.size).apply {
        System.arraycopy(linkId, 0, this, 0, 16)
        System.arraycopy(respX25519Pub, 0, this, 16, 32)
        System.arraycopy(respEd25519Pub, 0, this, 48, 32)
        if (signalling.isNotEmpty()) {
            System.arraycopy(signalling, 0, this, 80, signalling.size)
        }
    }

    fun buildProofData(
        signature: ByteArray,
        respX25519Pub: ByteArray,
        signalling: ByteArray,
    ): ByteArray = ByteArray(64 + 32 + signalling.size).apply {
        System.arraycopy(signature, 0, this, 0, 64)
        System.arraycopy(respX25519Pub, 0, this, 64, 32)
        if (signalling.isNotEmpty()) {
            System.arraycopy(signalling, 0, this, 96, signalling.size)
        }
    }

    fun buildIdentifyPayload(linkId: ByteArray, identity: RnsIdentity): ByteArray {
        val pub = identity.publicKey
        val signed = ByteArray(16 + 64).apply {
            System.arraycopy(linkId, 0, this, 0, 16)
            System.arraycopy(pub, 0, this, 16, 64)
        }
        val sig = identity.sign(signed)
        return ByteArray(64 + 64).apply {
            System.arraycopy(pub, 0, this, 0, 64)
            System.arraycopy(sig, 0, this, 64, 64)
        }
    }

    fun verifyIdentifyPayload(linkId: ByteArray, plaintext: ByteArray): RnsIdentity? {
        if (plaintext.size != 128) return null
        val pub = plaintext.copyOfRange(0, 64)
        val sig = plaintext.copyOfRange(64, 128)
        val signed = ByteArray(16 + 64).apply {
            System.arraycopy(linkId, 0, this, 0, 16)
            System.arraycopy(pub, 0, this, 16, 64)
        }
        val id = runCatching { RnsIdentity.fromPublicKey(pub) }.getOrNull() ?: return null
        return if (id.verify(signed, sig)) id else null
    }

    fun deriveSessionKey64(
        privateKey: ByteArray,
        peerPublicKey: ByteArray,
        linkId: ByteArray,
    ): ByteArray? {
        if (!X25519Curve.isValidPeerPublicKey(peerPublicKey)) return null
        val shared = X25519Curve.computeSharedSecret(privateKey, peerPublicKey)
        return try {
            RelaisCryptoPrimitives.hkdfSha256(
                ikm = shared,
                salt = linkId,
                info = ByteArray(0),
                length = 64,
            )
        } finally {
            RelaisCryptoPrimitives.wipeBytes(shared)
        }
    }

    fun encodeChannelEnvelope(msgType: Int, sequence: Int, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(6 + payload.size).apply {
            putShort((msgType and 0xFFFF).toShort())
            putShort(sequence.toShort())
            putShort((payload.size and 0xFFFF).toShort())
            put(payload)
        }.array()

    fun decodeChannelEnvelope(plaintext: ByteArray): RnsLink.ChannelMessage? {
        if (plaintext.size < 6) return null
        val bb = ByteBuffer.wrap(plaintext)
        val msgType = bb.short.toInt() and 0xFFFF
        val seq = bb.short.toInt() and 0xFFFF
        val len = bb.short.toInt() and 0xFFFF
        if (6 + len > plaintext.size) return null
        return RnsLink.ChannelMessage(msgType, seq, plaintext.copyOfRange(6, 6 + len))
    }

    fun computeLinkIdFromRequest(packet: RnsPacket): ByteArray {
        val hashable = packet.getHashablePart()
        val extra = (packet.data.size - RnsConstants.LINK_ECPUBSIZE).coerceAtLeast(0)
        val trimmed = if (extra > 0) hashable.copyOfRange(0, hashable.size - extra) else hashable
        return RelaisCryptoPrimitives.sha256(trimmed).copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES)
    }

    fun computePathHash(path: String): ByteArray =
        RelaisCryptoPrimitives.sha256(path.toByteArray(Charsets.UTF_8)).copyOfRange(0, 16)

    fun computeEffectiveLinkRequestCost(transport: RnsTransport, destinationHash: ByteArray): Double {
        val recalledCost = transport.pathTable.recallLinkCost(destinationHash)
        return when {
            !transport.stampConfig.stampLinkRequests -> 0.0
            recalledCost != null -> recalledCost
            transport.stampConfig.alwaysStampLinkRequests -> transport.stampConfig.defaultLinkRequestCost
            else -> 0.0
        }
    }

    fun computeInitiatorKeepaliveSleepMs(rttSeconds: Double): Long {
        val intervalMs = ((rttSeconds * (360.0 / 1.75)).coerceIn(5.0, 360.0) * 1000.0).toLong()
        return maxOf(4_000L, intervalMs - 1_000L)
    }
}
