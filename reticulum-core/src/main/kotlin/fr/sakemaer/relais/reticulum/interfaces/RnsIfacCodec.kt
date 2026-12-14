package fr.sakemaer.relais.reticulum.interfaces

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import java.io.ByteArrayOutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Canonical Reticulum Interface Access Code (IFAC) packet sealer/unsealer matching
 * `RNS.Reticulum.IFAC_SALT`, `RNS.Cryptography.hkdf`, and `RNS.Transport.handle_outgoing_ifac` / `handle_ifac`.
 */
class RnsIfacCodec private constructor(
    val ifacSize: Int,
    private val ifacKey: ByteArray,
    private val ifacIdentity: RnsIdentity,
) {
    fun maskOutgoing(raw: ByteArray): ByteArray {
        require(raw.size >= 2) { "IFAC requires at least a 2-byte Reticulum header" }
        val sig = ifacIdentity.sign(raw)
        val ifac = sig.copyOfRange(sig.size - ifacSize, sig.size)
        val totalLen = raw.size + ifacSize
        val mask = rnsHkdfSha256(ikm = ifac, salt = ifacKey, length = totalLen)
        return try {
            val out = ByteArray(totalLen)
            out[0] = ((((raw[0].toInt() and 0xFF) or IFAC_FLAG_BIT) xor (mask[0].toInt() and 0xFF)) or IFAC_FLAG_BIT).toByte()
            out[1] = ((raw[1].toInt() and 0xFF) xor (mask[1].toInt() and 0xFF)).toByte()
            System.arraycopy(ifac, 0, out, 2, ifacSize)
            for (j in 2 until raw.size) {
                val idx = j + ifacSize
                out[idx] = ((raw[j].toInt() and 0xFF) xor (mask[idx].toInt() and 0xFF)).toByte()
            }
            out
        } finally {
            RelaisCryptoPrimitives.wipeBytes(mask)
        }
    }

    fun unmaskAndVerifyIncoming(raw: ByteArray): ByteArray? {
        if (raw.size <= 2 + ifacSize) return null
        if ((raw[0].toInt() and IFAC_FLAG_BIT) != IFAC_FLAG_BIT) return null
        val ifac = raw.copyOfRange(2, 2 + ifacSize)
        val mask = rnsHkdfSha256(ikm = ifac, salt = ifacKey, length = raw.size)
        return try {
            val unmasked = ByteArray(raw.size - ifacSize)
            unmasked[0] = (((raw[0].toInt() and 0xFF) xor (mask[0].toInt() and 0xFF)) and 0x7F).toByte()
            unmasked[1] = ((raw[1].toInt() and 0xFF) xor (mask[1].toInt() and 0xFF)).toByte()
            for (j in 2 until unmasked.size) {
                val srcIdx = j + ifacSize
                unmasked[j] = ((raw[srcIdx].toInt() and 0xFF) xor (mask[srcIdx].toInt() and 0xFF)).toByte()
            }
            val expectedSig = ifacIdentity.sign(unmasked)
            val expectedIfac = expectedSig.copyOfRange(expectedSig.size - ifacSize, expectedSig.size)
            if (RelaisCryptoPrimitives.constantTimeEquals(ifac, expectedIfac)) unmasked else null
        } finally {
            RelaisCryptoPrimitives.wipeBytes(mask)
        }
    }

    fun wipe() {
        RelaisCryptoPrimitives.wipeBytes(ifacKey)
        ifacIdentity.wipe()
    }

    companion object {
        const val DEFAULT_TCP_IFAC_SIZE = 16
        const val MIN_IFAC_SIZE = 1
        const val MAX_IFAC_SIZE = 64
        private const val IFAC_FLAG_BIT = 0x80
        private val IFAC_SALT: ByteArray = RelaisCryptoPrimitives.hexToBytes(
            "adf54d882c9a9b80771eb4995d702d4a3e733391b2a0f53f416d9f907e55cff8",
        )

        fun fromCredentials(
            networkName: String?,
            passphrase: String?,
            ifacSize: Int = DEFAULT_TCP_IFAC_SIZE,
        ): RnsIfacCodec? {
            val cleanNet = networkName?.trim().orEmpty()
            val cleanPass = passphrase?.trim().orEmpty()
            if (cleanNet.isEmpty() && cleanPass.isEmpty()) return null

            val origin = ByteArrayOutputStream(64)
            if (cleanNet.isNotEmpty()) {
                origin.write(RelaisCryptoPrimitives.sha256(cleanNet.toByteArray(Charsets.UTF_8)))
            }
            if (cleanPass.isNotEmpty()) {
                origin.write(RelaisCryptoPrimitives.sha256(cleanPass.toByteArray(Charsets.UTF_8)))
            }
            val originHash = RelaisCryptoPrimitives.sha256(origin.toByteArray())
            val ifacKey = rnsHkdfSha256(ikm = originHash, salt = IFAC_SALT, length = 64)
            RelaisCryptoPrimitives.wipeBytes(originHash)

            val identity = RnsIdentity.fromPrivateKey(ifacKey)
            return RnsIfacCodec(
                ifacSize = ifacSize.coerceIn(MIN_IFAC_SIZE, MAX_IFAC_SIZE),
                ifacKey = ifacKey,
                ifacIdentity = identity,
            )
        }

        private val hmacThreadLocal = ThreadLocal.withInitial { Mac.getInstance("HmacSHA256") }

        private fun rnsHkdfSha256(ikm: ByteArray, salt: ByteArray, length: Int): ByteArray {
            require(length >= 1) { "Invalid HKDF output length: $length" }
            val mac = hmacThreadLocal.get()
            mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
            val prk = mac.doFinal(ikm)
            val prkSpec = SecretKeySpec(prk, "HmacSHA256")
            val out = ByteArray(length)
            var prevBlock = ByteArray(0)
            var offset = 0
            val blocks = (length + 31) / 32
            try {
                for (i in 0 until blocks) {
                    mac.init(prkSpec)
                    if (prevBlock.isNotEmpty()) {
                        mac.update(prevBlock)
                    }
                    mac.update(((i + 1) and 0xFF).toByte())
                    val next = mac.doFinal()
                    RelaisCryptoPrimitives.wipeBytes(prevBlock)
                    prevBlock = next
                    val copyLen = minOf(prevBlock.size, length - offset)
                    System.arraycopy(prevBlock, 0, out, offset, copyLen)
                    offset += copyLen
                }
                return out
            } finally {
                RelaisCryptoPrimitives.wipeBytes(prk)
                RelaisCryptoPrimitives.wipeBytes(prevBlock)
            }
        }
    }
}
