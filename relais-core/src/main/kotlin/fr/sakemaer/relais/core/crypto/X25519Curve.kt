package fr.sakemaer.relais.core.crypto

import java.security.SecureRandom
import java.util.Arrays

/**
 * Pure-Kotlin constant-time RFC 7748 X25519 Diffie-Hellman engine on Curve25519 (`2^255 - 19`).
 *
 * Works identically on Android API 30-35 and Desktop JVM without external native libs.
 * Rejects low-order points / all-zero shared secrets in constant time.
 */
object X25519Curve {

    const val KEY_BYTES = 32
    private val BASE_POINT_U9 = ByteArray(KEY_BYTES).apply { this[0] = 9 }

    data class KeyPair(
        val privateKey: ByteArray,
        val publicKey: ByteArray,
    ) {
        fun wipePrivate() {
            Arrays.fill(privateKey, 0.toByte())
        }
    }

    fun generateKeyPair(random: SecureRandom = SecureRandom()): KeyPair {
        val priv = ByteArray(KEY_BYTES)
        random.nextBytes(priv)
        clampScalarInPlace(priv)
        val pub = scalarMultBase(priv)
        return KeyPair(privateKey = priv, publicKey = pub)
    }

    fun publicKeyFromPrivate(privateKey32: ByteArray): ByteArray {
        require(privateKey32.size == KEY_BYTES) { "X25519 private key must be 32 bytes" }
        return scalarMultBase(privateKey32)
    }

    fun scalarMultBase(scalar32: ByteArray): ByteArray {
        return scalarMult(scalar32, BASE_POINT_U9)
    }

    /**
     * Computes raw RFC 7748 `X25519(k, u)`. Call [computeSharedSecret] for ECDH key agreement,
     * which additionally enforces constant-time non-zero validation.
     */
    fun scalarMult(scalar32: ByteArray, uCoordinate32: ByteArray): ByteArray {
        require(scalar32.size == KEY_BYTES) { "Scalar must be 32 bytes" }
        require(uCoordinate32.size == KEY_BYTES) { "u-coordinate must be 32 bytes" }

        val k = scalar32.copyOf()
        clampScalarInPlace(k)

        val uBytes = uCoordinate32.copyOf()
        // RFC 7748 Section 5: mask the most significant bit of the final byte
        uBytes[31] = (uBytes[31].toInt() and 0x7F).toByte()

        val x1 = LongArray(16)
        unpack25519(x1, uBytes)

        val x2 = LongArray(16).also { it[0] = 1L }
        val z2 = LongArray(16)
        val x3 = x1.copyOf()
        val z3 = LongArray(16).also { it[0] = 1L }

        val a = LongArray(16)
        val aa = LongArray(16)
        val b = LongArray(16)
        val bb = LongArray(16)
        val e = LongArray(16)
        val c = LongArray(16)
        val d = LongArray(16)
        val da = LongArray(16)
        val cb = LongArray(16)
        val t0 = LongArray(16)
        val t1 = LongArray(16)

        var swap = 0L
        try {
            for (pos in 254 downTo 0) {
                val kt = ((k[pos ushr 3].toInt() ushr (pos and 7)) and 1).toLong()
                swap = swap xor kt
                cswap(swap, x2, x3)
                cswap(swap, z2, z3)
                swap = kt

                feAdd(a, x2, z2)
                feSquare(aa, a)
                feSub(b, x2, z2)
                feSquare(bb, b)
                feSub(e, aa, bb)
                feAdd(c, x3, z3)
                feSub(d, x3, z3)
                feMul(da, d, a)
                feMul(cb, c, b)

                feAdd(t0, da, cb)
                feSquare(x3, t0)

                feSub(t0, da, cb)
                feSquare(t1, t0)
                feMul(z3, x1, t1)

                feMul(x2, aa, bb)

                feMul121665(t0, e)
                feAdd(t1, aa, t0)
                feMul(z2, e, t1)
            }
            cswap(swap, x2, x3)
            cswap(swap, z2, z3)

            feInvert(t0, z2)
            feMul(t1, x2, t0)
            val out = ByteArray(KEY_BYTES)
            pack25519(out, t1)
            return out
        } finally {
            Arrays.fill(k, 0.toByte())
            Arrays.fill(x2, 0L)
            Arrays.fill(z2, 0L)
            Arrays.fill(x3, 0L)
            Arrays.fill(z3, 0L)
            Arrays.fill(t0, 0L)
            Arrays.fill(t1, 0L)
        }
    }

    /**
     * Computes `X25519(myPrivateKey32, peerPublicKey32)` and rejects all-zero output (low-order peer keys).
     */
    fun computeSharedSecret(myPrivateKey32: ByteArray, peerPublicKey32: ByteArray): ByteArray {
        val secret = scalarMult(myPrivateKey32, peerPublicKey32)
        if (isAllZeroConstantTime(secret)) {
            Arrays.fill(secret, 0.toByte())
            throw SecurityException("Rejected low-order X25519 public key")
        }
        return secret
    }

    /**
     * Validates that a candidate 32-byte public key is well-sized and does not lie in the small subgroup.
     */
    fun isValidPeerPublicKey(peerPublicKey: ByteArray?): Boolean {
        if (peerPublicKey == null || peerPublicKey.size != KEY_BYTES) return false
        if (isAllZeroConstantTime(peerPublicKey)) return false
        // Check that multiplying by a clamped test scalar does not collapse to 0
        val probe = ByteArray(KEY_BYTES).apply {
            this[0] = 0x48
            this[31] = 0x40
        }
        val out = scalarMult(probe, peerPublicKey)
        val nonZero = !isAllZeroConstantTime(out)
        Arrays.fill(out, 0.toByte())
        return nonZero
    }

    fun isAllZeroConstantTime(bytes: ByteArray): Boolean {
        var acc = 0
        for (b in bytes) {
            acc = acc or (b.toInt() and 0xFF)
        }
        return acc == 0
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or ((a[i].toInt() xor b[i].toInt()) and 0xFF)
        }
        return diff == 0
    }

    private fun clampScalarInPlace(k: ByteArray) {
        k[0] = (k[0].toInt() and 248).toByte()
        k[31] = (k[31].toInt() and 127).toByte()
        k[31] = (k[31].toInt() or 64).toByte()
    }

    private fun unpack25519(out: LongArray, input: ByteArray) {
        for (i in 0 until 16) {
            val lo = input[2 * i].toLong() and 0xFFL
            val hi = input[2 * i + 1].toLong() and 0xFFL
            out[i] = lo or (hi shl 8)
        }
        out[15] = out[15] and 0x7FFFL
    }

    private fun carry25519(elem: LongArray) {
        for (i in 0 until 16) {
            elem[i] += 65536L
            val c = elem[i] shr 16
            if (i < 15) {
                elem[i + 1] += c - 1L
            } else {
                elem[0] += 38L * (c - 1L)
            }
            elem[i] -= c shl 16
        }
    }

    private fun cswap(swapBit: Long, p: LongArray, q: LongArray) {
        val mask = -(swapBit and 1L)
        for (i in 0 until 16) {
            val t = mask and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    private fun pack25519(out: ByteArray, input: LongArray) {
        val t = input.copyOf()
        val m = LongArray(16)
        carry25519(t)
        carry25519(t)
        carry25519(t)

        repeat(2) {
            m[0] = t[0] - 0xFFEDL
            for (i in 1..14) {
                m[i] = t[i] - 0xFFFFL - ((m[i - 1] shr 16) and 1L)
                m[i - 1] = m[i - 1] and 0xFFFFL
            }
            m[15] = t[15] - 0x7FFFL - ((m[14] shr 16) and 1L)
            val borrow = (m[15] shr 16) and 1L
            m[14] = m[14] and 0xFFFFL
            cswap(1L - borrow, t, m)
        }

        for (i in 0 until 16) {
            out[2 * i] = (t[i] and 0xFFL).toByte()
            out[2 * i + 1] = ((t[i] ushr 8) and 0xFFL).toByte()
        }
    }

    private fun feAdd(out: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) {
            out[i] = a[i] + b[i]
        }
    }

    private fun feSub(out: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) {
            out[i] = a[i] - b[i]
        }
    }

    private fun feMul121665(out: LongArray, a: LongArray) {
        for (i in 0 until 16) {
            out[i] = a[i] * 121665L
        }
        carry25519(out)
    }

    private fun feMul(out: LongArray, a: LongArray, b: LongArray) {
        val prod = LongArray(31)
        for (i in 0 until 16) {
            val ai = a[i]
            for (j in 0 until 16) {
                prod[i + j] += ai * b[j]
            }
        }
        for (i in 0 until 15) {
            prod[i] += 38L * prod[i + 16]
        }
        System.arraycopy(prod, 0, out, 0, 16)
        carry25519(out)
        carry25519(out)
    }

    private fun feSquare(out: LongArray, a: LongArray) {
        feMul(out, a, a)
    }

    private fun feInvert(out: LongArray, input: LongArray) {
        val c = input.copyOf()
        for (i in 253 downTo 0) {
            feSquare(c, c)
            if (i != 2 && i != 4) {
                feMul(c, c, input)
            }
        }
        System.arraycopy(c, 0, out, 0, 16)
    }
}
