package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import kotlinx.coroutines.yield
import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/**
 * LXMF Proof-of-Work stamp workblock generator & validator.
 */
object LxmfStamp {

    fun generateWorkblock(
        material: ByteArray,
        expandRounds: Int = LxmfConstants.WORKBLOCK_EXPAND_ROUNDS,
    ): ByteArray {
        val out = ByteArrayOutputStream(expandRounds * 256)
        for (n in 0 until expandRounds) {
            val nBytes = MinimalMsgPack.pack(n)
            val saltInput = ByteArray(material.size + nBytes.size)
            System.arraycopy(material, 0, saltInput, 0, material.size)
            System.arraycopy(nBytes, 0, saltInput, material.size, nBytes.size)
            val salt = RelaisCryptoPrimitives.sha256(saltInput)
            val block = RelaisCryptoPrimitives.hkdfSha256(
                ikm = material,
                salt = salt,
                info = ByteArray(0),
                length = 256,
            )
            out.write(block)
        }
        return out.toByteArray()
    }

    fun stampValue(workblock: ByteArray, stamp: ByteArray): Int {
        val buf = ByteArray(workblock.size + stamp.size)
        System.arraycopy(workblock, 0, buf, 0, workblock.size)
        System.arraycopy(stamp, 0, buf, workblock.size, stamp.size)
        val digest = RelaisCryptoPrimitives.sha256(buf)
        var leadingZeros = 0
        for (b in digest) {
            val ub = b.toInt() and 0xFF
            if (ub == 0) {
                leadingZeros += 8
            } else {
                leadingZeros += Integer.numberOfLeadingZeros(ub) - 24
                break
            }
        }
        return leadingZeros
    }

    fun isStampValid(
        stamp: ByteArray,
        targetCost: Int,
        workblock: ByteArray,
    ): Boolean {
        if (targetCost <= 0) return true
        if (stamp.size != LxmfConstants.STAMP_SIZE) return false
        return stampValue(workblock, stamp) >= targetCost
    }

    suspend fun generateStamp(
        messageId: ByteArray,
        targetCost: Int,
        expandRounds: Int = LxmfConstants.WORKBLOCK_EXPAND_ROUNDS,
        maxRounds: Int = 250_000,
        random: SecureRandom = SecureRandom(),
    ): ByteArray? {
        if (targetCost <= 0) return null
        val workblock = generateWorkblock(messageId, expandRounds)
        val candidate = ByteArray(LxmfConstants.STAMP_SIZE)
        for (round in 0 until maxRounds) {
            random.nextBytes(candidate)
            if (stampValue(workblock, candidate) >= targetCost) {
                return candidate.copyOf()
            }
            if (round and 0xFF == 0xFF) {
                yield()
            }
        }
        return null
    }
}
