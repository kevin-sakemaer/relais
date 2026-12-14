package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.crypto.X25519Curve
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import java.math.BigInteger
import kotlin.math.floor

/**
 * Reticulum 1.6.x & LXMF 1.3.x Proof-of-Work Stamp engine matching `RNS/Stamps.py` bit-for-bit.
 *
 * Implements:
 * - Authoritative 256-entry fixed-point `TAB` and 8-bit fractional cost encoding (`cost_to_fp` / `target_from_fp`).
 * - Destination announce stamp & `lr_cost` validation (`stamp_value`, `stamp_valid`).
 * - Fast multi-threaded SHA-256 midstate generator for destination, path-request, and LXMF stamps.
 * - Fast multi-threaded X25519 keystamp generator for `LINKREQUEST`s (JCA native when available + pure-Kotlin fallback).
 */
object RnsStamps {

    const val MANTISSA_BITS = 33
    const val COST_FP_BITS = 8
    const val COST_FP = 1 shl COST_FP_BITS // 256

    const val TAB_DIGEST = "55ba3ce1df224895b0dfdc102eb4359fc2f5a7efefee68df0cc90c8a8ac24f48"
    const val PRM_DIGEST = "21436fc98e76a12cad7c52ebeb6ab76c2ae93b4cd768949df7fdd4e2f98c378d"

    // Authoritative 256-entry normalized mantissa lookup table verbatim from RNS/Stamps.py 1.6.2
    val TAB: LongArray = longArrayOf(
        0x200000000L, 0x201635f4bL, 0x202c7b53fL, 0x2042d0287L, 0x2059347ceL, 0x206fa85c2L,
        0x20862bd0dL, 0x209cbee5eL, 0x20b361a62L, 0x20ca141c7L, 0x20e0d653bL, 0x20f7a856eL,
        0x210e8a30eL, 0x21257beccL, 0x213c7d958L, 0x21538f363L, 0x216ab0d9fL, 0x2181e28bcL,
        0x21992456eL, 0x21b076467L, 0x21c7d865aL, 0x21df4abfbL, 0x21f6cd5ffL, 0x220e6051aL,
        0x222603a02L, 0x223db756bL, 0x22557b80dL, 0x226d5029eL, 0x2285355d5L, 0x229d2b269L,
        0x22b531914L, 0x22cd48a8eL, 0x22e57078fL, 0x22fda90d2L, 0x2315f2711L, 0x232e4cb06L,
        0x2346b7d6dL, 0x235f33f02L, 0x2377c1080L, 0x23905f2a5L, 0x23a90e62dL, 0x23c1cebd6L,
        0x23daa045fL, 0x23f383087L, 0x240c7710cL, 0x24257c6afL, 0x243e9322fL, 0x2457bb44fL,
        0x2470f4dceL, 0x248a3ff70L, 0x24a39c9f6L, 0x24bd0ae23L, 0x24d68acbcL, 0x24f01c683L,
        0x2509bfc3eL, 0x252374eb2L, 0x253d3bea3L, 0x255714cdaL, 0x2570ffa1bL, 0x258afc72eL,
        0x25a50b4dcL, 0x25bf2c3ecL, 0x25d95f527L, 0x25f3a4957L, 0x260dfc146L, 0x262865dbdL,
        0x2642e1f89L, 0x265d70775L, 0x26781164cL, 0x2692c4cdcL, 0x26ad8abf2L, 0x26c86345bL,
        0x26e34e6e7L, 0x26fe4c463L, 0x27195cda0L, 0x27348036eL, 0x274fb669cL, 0x276aff7fdL,
        0x27865b862L, 0x27a1ca89dL, 0x27bd4c982L, 0x27d8e1be3L, 0x27f48a095L, 0x28104586cL,
        0x282c1443eL, 0x2847f64e1L, 0x2863ebb2aL, 0x287ff47f0L, 0x289c10c0cL, 0x28b840854L,
        0x28d483da3L, 0x28f0dacd1L, 0x290d456b8L, 0x2929c3c32L, 0x294655e1aL, 0x2962fbd4dL,
        0x297fb5aa6L, 0x299c83702L, 0x29b96533fL, 0x29d65b03bL, 0x29f364ed3L, 0x2a1082fe8L,
        0x2a2db5459L, 0x2a4afbd07L, 0x2a6856ad3L, 0x2a85c5e9eL, 0x2aa34994bL, 0x2ac0e1bbdL,
        0x2ade8e6d6L, 0x2afc4fb7cL, 0x2b1a25a92L, 0x2b38104ffL, 0x2b560fba9L, 0x2b7423f75L,
        0x2b924d14bL, 0x2bb08b213L, 0x2bcede2b5L, 0x2bed4641bL, 0x2c0bc372eL, 0x2c2a55cd9L,
        0x2c48fd607L, 0x2c67ba3a3L, 0x2c868c699L, 0x2ca573fd7L, 0x2cc47104aL, 0x2ce3838e1L,
        0x2d02aba89L, 0x2d21e9633L, 0x2d413cccfL, 0x2d60a5f4eL, 0x2d8024ea1L, 0x2d9fb9bbaL,
        0x2dbf6478cL, 0x2ddf2530bL, 0x2dfefbf2aL, 0x2e1ee8cdeL, 0x2e3eebd1dL, 0x2e5f050ddL,
        0x2e7f34914L, 0x2e9f7a6baL, 0x2ebfd6ac8L, 0x2ee049635L, 0x2f00d29fbL, 0x2f2172715L,
        0x2f4228e7dL, 0x2f62f612eL, 0x2f83da026L, 0x2fa4d4c5fL, 0x2fc5e66d9L, 0x2fe70f092L,
        0x30084ea87L, 0x3029a55baL, 0x304b13329L, 0x306c983d7L, 0x308e348c4L, 0x30afe82f3L,
        0x30d1b3368L, 0x30f395b26L, 0x31158fb31L, 0x3137a148fL, 0x3159ca845L, 0x317c0b75aL,
        0x319e642d6L, 0x31c0d4bc1L, 0x31e35d322L, 0x3205fda05L, 0x3228b6172L, 0x324b86a75L,
        0x326e6f619L, 0x32917056bL, 0x32b489979L, 0x32d7bb34eL, 0x32fb053fbL, 0x331e67c8fL,
        0x3341e2e19L, 0x3365769aaL, 0x338923054L, 0x33ace8329L, 0x33d0c633cL, 0x33f4bd1a0L,
        0x3418ccf6bL, 0x343cf5db1L, 0x346137d89L, 0x348593008L, 0x34aa07647L, 0x34ce9515eL,
        0x34f33c266L, 0x3517fca78L, 0x353cd6aafL, 0x3561ca426L, 0x3586d77faL, 0x35abfe747L,
        0x35d13f32bL, 0x35f699cc4L, 0x361c0e531L, 0x36419cd93L, 0x366745709L, 0x368d082b6L,
        0x36b2e51bcL, 0x36d8dc53eL, 0x36feede5fL, 0x372519e44L, 0x374b60614L, 0x3771c16f3L,
        0x37983d209L, 0x37bed387eL, 0x37e584b7aL, 0x380c50c28L, 0x383337bb0L, 0x385a39b3fL,
        0x388156bffL, 0x38a88ef1fL, 0x38cfe25caL, 0x38f751131L, 0x391edb280L, 0x394680aeaL,
        0x396e41b9dL, 0x39961e5cdL, 0x39be16aabL, 0x39e62ab6bL, 0x3a0e5a940L, 0x3a36a6561L,
        0x3a5f0e101L, 0x3a8791d59L, 0x3ab031b9fL, 0x3ad8edd0cL, 0x3b01c62d9L, 0x3b2abae3fL,
        0x3b53cc07bL, 0x3b7cf9ac7L, 0x3ba643e60L, 0x3bcfaac83L, 0x3bf92e66fL, 0x3c22ced63L,
        0x3c4c8c29eL, 0x3c7666762L, 0x3ca05dcf1L, 0x3cca7248cL, 0x3cf4a3f78L, 0x3d1ef2ef9L,
        0x3d495f454L, 0x3d73e90cfL, 0x3d9e905b1L, 0x3dc955443L, 0x3df437dccL, 0x3e1f38396L,
        0x3e4a566edL, 0x3e759291bL, 0x3ea0ecb6dL, 0x3ecc64f31L, 0x3ef7fb5b3L, 0x3f23b0044L,
        0x3f4f83033L, 0x3f7b746d2L, 0x3fa784571L, 0x3fd3b2d65L,
    )

    data class StampResult(
        val stamp: ByteArray,
        val value: Double,
    )

    data class StampedKeyResult(
        val keyPair: X25519Curve.KeyPair,
        val value: Double,
    )

    internal fun FastSha256Midstate(material: ByteArray, suffixLen: Int): Sha256MidstateEngine =
        Sha256MidstateEngine(material, suffixLen)

    fun verifyAuthoritativeTable(): Boolean {
        if (TAB.size != COST_FP) return false
        if (TAB[0] != (1L shl MANTISSA_BITS)) return false
        for (i in 1 until TAB.size) {
            if (TAB[i] <= TAB[i - 1]) return false
        }
        val tabCsv = TAB.joinToString(",")
        val tabDigest = RelaisCryptoPrimitives.sha256Hex(tabCsv.toByteArray(Charsets.US_ASCII))
        if (tabDigest != TAB_DIGEST) return false
        val prmStr = "master|$TAB_DIGEST|$MANTISSA_BITS|${TAB.size}|$COST_FP_BITS|$COST_FP|"
        val prmDigest = RelaisCryptoPrimitives.sha256Hex(prmStr.toByteArray(Charsets.UTF_8))
        return prmDigest == PRM_DIGEST
    }

    fun costToFp(cost: Double): Int {
        val v = floor(cost * COST_FP + 0.5).toInt()
        val maxFp = (RnsConstants.STAMP_COST_CAP * COST_FP).toInt()
        return v.coerceIn(0, maxFp)
    }

    fun fpToBytes(fp: Int): ByteArray = byteArrayOf(
        ((fp ushr COST_FP_BITS) and 0xFF).toByte(),
        (fp and 0xFF).toByte(),
    )

    fun costToBytes(cost: Double): ByteArray = fpToBytes(costToFp(cost))

    fun fpFromBytes(b: ByteArray, offset: Int = 0): Int =
        ((b[offset].toInt() and 0xFF) shl COST_FP_BITS) or (b[offset + 1].toInt() and 0xFF)

    fun costFromFp(fp: Int): Double = fp.toDouble() / COST_FP

    fun costFromBytes(b: ByteArray, offset: Int = 0): Double = costFromFp(fpFromBytes(b, offset))

    fun quantizeCost(cost: Double): Double = costFromFp(costToFp(cost))

    fun targetFromFp(fp: Int): BigInteger {
        val clamped = fp.coerceIn(0, (RnsConstants.STAMP_COST_CAP * COST_FP).toInt())
        val diff = 256 * COST_FP - clamped
        val i = diff / COST_FP
        val f = diff % COST_FP
        return BigInteger.valueOf(TAB[f]).shiftLeft(i).shiftRight(MANTISSA_BITS)
    }

    fun targetFromCost(cost: Double): BigInteger = targetFromFp(costToFp(cost))

    fun targetBytes32FromFp(fp: Int): ByteArray {
        val target = targetFromFp(fp)
        val raw = target.toByteArray()
        val out = ByteArray(32)
        if (raw.size >= 33 && raw[0] == 0.toByte() && raw.size == 33) {
            System.arraycopy(raw, 1, out, 0, 32)
            return out
        }
        if (raw.size > 32) {
            // e.g. fp == 0 => 2^256; saturate all 32 bytes to 0xFF
            out.fill(0xFF.toByte())
            return out
        }
        System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
        return out
    }

    private fun bisectRight(tab: LongArray, value: Long): Int {
        var lo = 0
        var hi = tab.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (tab[mid] <= value) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }

    fun stampValue(workblock: ByteArray, stamp: ByteArray): Double {
        val input = ByteArray(workblock.size + stamp.size).apply {
            System.arraycopy(workblock, 0, this, 0, workblock.size)
            System.arraycopy(stamp, 0, this, workblock.size, stamp.size)
        }
        val digest = RelaisCryptoPrimitives.sha256(input)
        val hn = BigInteger(1, digest)
        if (hn.signum() == 0) return 256.0
        val nb = MANTISSA_BITS + 1 // 34
        val bl = hn.bitLength()
        val lz = 256 - bl
        val mn = if (bl > nb) {
            hn.shiftRight(bl - nb).toLong()
        } else {
            hn.shiftLeft(nb - bl).toLong()
        }
        val climb = bisectRight(TAB, mn)
        val valueFp = ((lz + 1) shl COST_FP_BITS) - climb
        return costFromFp(valueFp)
    }

    fun stampValid(stamp: ByteArray, targetCost: Double, workblock: ByteArray): Boolean {
        if (targetCost <= 0.0) return true
        val target = targetFromFp(costToFp(targetCost))
        val input = ByteArray(workblock.size + stamp.size).apply {
            System.arraycopy(workblock, 0, this, 0, workblock.size)
            System.arraycopy(stamp, 0, this, workblock.size, stamp.size)
        }
        val digest = RelaisCryptoPrimitives.sha256(input)
        return BigInteger(1, digest) <= target
    }

    fun defaultWorkerCount(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 6)

    suspend fun generateStamp(
        material: ByteArray,
        targetCost: Double,
        stampSize: Int = RnsConstants.STAMP_LENGTH,
        timeoutMs: Long = 45_000L,
        workerCount: Int = defaultWorkerCount(),
    ): StampResult? = runInterruptible(Dispatchers.IO) {
        generateStampBlocking(material, targetCost, stampSize, timeoutMs, workerCount)
    }.also { currentCoroutineContext().ensureActive() }

    suspend fun generateStampedKey(
        material: ByteArray,
        targetCost: Double,
        timeoutMs: Long = 15_000L,
        workerCount: Int = defaultWorkerCount(),
    ): StampedKeyResult? = runInterruptible(Dispatchers.IO) {
        generateStampedKeyBlocking(material, targetCost, timeoutMs, workerCount)
    }.also { currentCoroutineContext().ensureActive() }

    fun generateStampBlocking(
        material: ByteArray,
        targetCost: Double,
        stampSize: Int = RnsConstants.STAMP_LENGTH,
        timeoutMs: Long = 45_000L,
        workerCount: Int = defaultWorkerCount(),
    ): StampResult? = RnsStampMiners.generateStampBlocking(material, targetCost, stampSize, timeoutMs, workerCount)

    fun generateStampedKeyBlocking(
        material: ByteArray,
        targetCost: Double,
        timeoutMs: Long = 15_000L,
        workerCount: Int = defaultWorkerCount(),
    ): StampedKeyResult? = RnsStampMiners.generateStampedKeyBlocking(material, targetCost, timeoutMs, workerCount)
}
