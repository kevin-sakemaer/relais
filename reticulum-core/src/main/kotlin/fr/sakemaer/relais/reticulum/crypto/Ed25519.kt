package fr.sakemaer.relais.reticulum.crypto

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.math.BigInteger
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom

/**
 * Pure-Kotlin RFC 8032 Ed25519 signature engine over raw 32-byte seeds and public keys.
 *
 * Uses extended twisted Edwards coordinates `(X, Y, Z, T)` over `GF(2^255 - 19)` with canonical
 * encoding and `S < L` verification so behavior is 100% identical across OpenJDK 17 and Android API 34/35.
 */
object Ed25519 {

    const val SEED_BYTES = 32
    const val PUBLIC_KEY_BYTES = 32
    const val SIGNATURE_BYTES = 64

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val TWO_D: BigInteger = D.shiftLeft(1).mod(P)
    private val SQRT_M1: BigInteger = BigInteger.valueOf(2)
        .modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)
    private val P_MINUS_2: BigInteger = P.subtract(BigInteger.TWO)
    private val P_MINUS_5_DIV_8: BigInteger = P.subtract(BigInteger.valueOf(5)).shiftRight(3)

    private val B_Y: BigInteger = BigInteger.valueOf(4)
        .multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
    private val B_X: BigInteger = recoverX(B_Y, 0)
        ?: error("Invalid Ed25519 base point")
    private val BASE_POINT = Point(
        x = B_X,
        y = B_Y,
        z = BigInteger.ONE,
        t = B_X.multiply(B_Y).mod(P),
    )

    private val ZERO_POINT = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

    private data class Point(
        val x: BigInteger,
        val y: BigInteger,
        val z: BigInteger,
        val t: BigInteger,
    )

    data class KeyPair(
        val seed: ByteArray,
        val publicKey: ByteArray,
    ) {
        fun wipeSeed() {
            RelaisCryptoPrimitives.wipeBytes(seed)
        }
    }

    fun generateKeyPair(random: SecureRandom = SecureRandom()): KeyPair {
        val seed = ByteArray(SEED_BYTES)
        random.nextBytes(seed)
        val pub = publicKeyFromSeed(seed)
        return KeyPair(seed = seed, publicKey = pub)
    }

    fun publicKeyFromSeed(seed32: ByteArray): ByteArray {
        require(seed32.size == SEED_BYTES) { "Ed25519 seed must be 32 bytes" }
        val h = sha512(seed32)
        val scalar = clampScalar(h.copyOfRange(0, 32))
        val point = scalarMult(BASE_POINT, scalar)
        RelaisCryptoPrimitives.wipeBytes(h)
        return encodePoint(point)
    }

    class PreparedSigner internal constructor(
        private var jcaPrivateKey: PrivateKey?,
        private val a: BigInteger,
        private var prefix32: ByteArray?,
        private val pubKey32: ByteArray,
    ) {
        fun sign(vararg parts: ByteArray): ByteArray {
            val jca = jcaPrivateKey
            if (jca != null) {
                Ed25519JcaAccelerator.sign(jca, *parts)?.let { return it }
            }
            val pfx = prefix32 ?: error("PreparedSigner has been wiped")
            return signWithExpanded(a, pfx, pubKey32, parts)
        }

        fun wipe() {
            jcaPrivateKey = null
            RelaisCryptoPrimitives.wipeBytes(prefix32)
            prefix32 = null
        }
    }

    fun isCanonicalS(signature64: ByteArray): Boolean =
        signature64.size == SIGNATURE_BYTES && leBytesToBigInt(signature64.copyOfRange(32, 64)) < L

    fun prepareSigner(seed32: ByteArray): PreparedSigner {
        require(seed32.size == SEED_BYTES) { "Ed25519 seed must be 32 bytes" }
        val h = sha512(seed32)
        val aBytes = clampScalarBytes(h.copyOfRange(0, 32))
        val a = leBytesToBigInt(aBytes)
        val prefix = h.copyOfRange(32, 64)
        val pubKey = encodePoint(scalarMult(BASE_POINT, a))
        RelaisCryptoPrimitives.wipeBytes(h)
        RelaisCryptoPrimitives.wipeBytes(aBytes)
        return PreparedSigner(Ed25519JcaAccelerator.createPrivateKey(seed32), a, prefix, pubKey)
    }

    fun sign(seed32: ByteArray, message: ByteArray): ByteArray =
        signParts(seed32, message)

    fun signParts(seed32: ByteArray, vararg parts: ByteArray): ByteArray {
        require(seed32.size == SEED_BYTES) { "Ed25519 seed must be 32 bytes" }
        Ed25519JcaAccelerator.createPrivateKey(seed32)?.let { priv ->
            Ed25519JcaAccelerator.sign(priv, *parts)?.let { return it }
        }
        val h = sha512(seed32)
        val aBytes = clampScalarBytes(h.copyOfRange(0, 32))
        val a = leBytesToBigInt(aBytes)
        val prefix = h.copyOfRange(32, 64)
        val pubKey = encodePoint(scalarMult(BASE_POINT, a))
        return try {
            signWithExpanded(a, prefix, pubKey, parts)
        } finally {
            RelaisCryptoPrimitives.wipeBytes(h)
            RelaisCryptoPrimitives.wipeBytes(aBytes)
            RelaisCryptoPrimitives.wipeBytes(prefix)
        }
    }

    private fun signWithExpanded(
        a: BigInteger,
        prefix: ByteArray,
        pubKey: ByteArray,
        parts: Array<out ByteArray>,
    ): ByteArray {
        val rMd = MessageDigest.getInstance("SHA-512")
        rMd.update(prefix)
        for (p in parts) rMd.update(p)
        return finishStreamSign(a, rMd.digest()) { rEncoded ->
            val kMd = MessageDigest.getInstance("SHA-512")
            kMd.update(rEncoded); kMd.update(pubKey)
            for (p in parts) kMd.update(p)
            kMd.digest()
        }
    }

    fun verify(publicKey32: ByteArray, message: ByteArray, signature64: ByteArray): Boolean =
        verifyParts(publicKey32, signature64, message)

    fun verifyParts(publicKey32: ByteArray, signature64: ByteArray, vararg parts: ByteArray): Boolean {
        if (publicKey32.size != PUBLIC_KEY_BYTES || !isCanonicalS(signature64)) return false
        Ed25519JcaAccelerator.createPublicKey(publicKey32)?.let { pub ->
            Ed25519JcaAccelerator.verify(pub, signature64, *parts)?.let { return it }
        }
        val kMd = MessageDigest.getInstance("SHA-512")
        kMd.update(signature64, 0, 32); kMd.update(publicKey32)
        for (p in parts) kMd.update(p)
        return finishStreamVerify(publicKey32, signature64, kMd.digest())
    }

    internal fun verifySliceParts(
        publicKey32: ByteArray,
        signature64: ByteArray,
        prefix1: ByteArray,
        prefix2: ByteArray,
        sliceBuf: ByteArray,
        sliceOff: Int,
        sliceLen: Int,
        suffix: ByteArray,
    ): Boolean {
        if (publicKey32.size != PUBLIC_KEY_BYTES || !isCanonicalS(signature64)) return false
        Ed25519JcaAccelerator.createPublicKey(publicKey32)?.let { pub ->
            Ed25519JcaAccelerator.verifySliceParts(pub, signature64, prefix1, prefix2, sliceBuf, sliceOff, sliceLen, suffix)?.let { return it }
        }
        val kMd = MessageDigest.getInstance("SHA-512")
        kMd.update(signature64, 0, 32); kMd.update(publicKey32)
        kMd.update(prefix1); kMd.update(prefix2)
        kMd.update(sliceBuf, sliceOff, sliceLen); kMd.update(suffix)
        return finishStreamVerify(publicKey32, signature64, kMd.digest())
    }

    internal data class StreamingSeedMaterial(
        val a: BigInteger,
        val prefix32: ByteArray,
        val pubKey32: ByteArray,
    )

    internal fun expandSeedForStreaming(seed32: ByteArray): StreamingSeedMaterial {
        require(seed32.size == SEED_BYTES) { "Ed25519 seed must be 32 bytes" }
        val h = sha512(seed32)
        val aBytes = clampScalarBytes(h.copyOfRange(0, 32))
        val a = leBytesToBigInt(aBytes)
        val prefix = h.copyOfRange(32, 64)
        val pubKey = encodePoint(scalarMult(BASE_POINT, a))
        RelaisCryptoPrimitives.wipeBytes(h)
        RelaisCryptoPrimitives.wipeBytes(aBytes)
        return StreamingSeedMaterial(a, prefix, pubKey)
    }

    internal fun finishStreamSign(
        a: BigInteger,
        rDigest: ByteArray,
        kDigestProvider: (rEncoded: ByteArray) -> ByteArray,
    ): ByteArray {
        val r = leBytesToBigInt(rDigest).mod(L)
        val rEncoded = encodePoint(scalarMult(BASE_POINT, r))
        val kDigest = kDigestProvider(rEncoded)
        val k = leBytesToBigInt(kDigest).mod(L)
        val sEncoded = bigIntToLeBytes32(r.add(k.multiply(a)).mod(L))
        RelaisCryptoPrimitives.wipeBytes(rDigest)
        RelaisCryptoPrimitives.wipeBytes(kDigest)
        return ByteArray(SIGNATURE_BYTES).apply {
            System.arraycopy(rEncoded, 0, this, 0, 32)
            System.arraycopy(sEncoded, 0, this, 32, 32)
        }
    }

    internal fun finishStreamVerify(publicKey32: ByteArray, signature64: ByteArray, kDigest: ByteArray): Boolean {
        if (publicKey32.size != PUBLIC_KEY_BYTES || !isCanonicalS(signature64)) return false
        val aPoint = decodePoint(publicKey32) ?: return false
        val rPoint = decodePoint(signature64.copyOfRange(0, 32)) ?: return false
        val s = leBytesToBigInt(signature64.copyOfRange(32, 64))
        return completeVerify(aPoint, rPoint, s, kDigest)
    }

    private fun completeVerify(aPoint: Point, rPoint: Point, s: BigInteger, kDigest: ByteArray): Boolean {
        val k = leBytesToBigInt(kDigest).mod(L)
        val sb = scalarMult(BASE_POINT, s)
        val ka = scalarMult(aPoint, k)
        val rhs = pointAdd(rPoint, ka)
        val lhs8 = mulBy8(sb)
        val rhs8 = mulBy8(rhs)
        return pointsEqual(lhs8, rhs8)
    }

    private fun mulBy8(pt: Point): Point {
        val p2 = pointDouble(pt)
        val p4 = pointDouble(p2)
        return pointDouble(p4)
    }

    private fun pointsEqual(p: Point, q: Point): Boolean {
        val x1z2 = p.x.multiply(q.z).mod(P)
        val x2z1 = q.x.multiply(p.z).mod(P)
        if (x1z2 != x2z1) return false
        val y1z2 = p.y.multiply(q.z).mod(P)
        val y2z1 = q.y.multiply(p.z).mod(P)
        return y1z2 == y2z1
    }

    private fun pointAdd(p: Point, q: Point): Point {
        val a = p.y.subtract(p.x).multiply(q.y.subtract(q.x)).mod(P)
        val b = p.y.add(p.x).multiply(q.y.add(q.x)).mod(P)
        val c = p.t.multiply(TWO_D).multiply(q.t).mod(P)
        val d = p.z.shiftLeft(1).multiply(q.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return Point(
            x = e.multiply(f).mod(P),
            y = g.multiply(h).mod(P),
            z = f.multiply(g).mod(P),
            t = e.multiply(h).mod(P),
        )
    }

    private fun pointDouble(p: Point): Point {
        val a = p.x.multiply(p.x).mod(P)
        val b = p.y.multiply(p.y).mod(P)
        val c = p.z.multiply(p.z).shiftLeft(1).mod(P)
        val h = a.add(b).mod(P)
        val xPlusY = p.x.add(p.y).mod(P)
        val e = xPlusY.multiply(xPlusY).mod(P).subtract(h).mod(P)
        val g = b.subtract(a).mod(P)
        val f = c.subtract(g).mod(P)
        return Point(
            x = e.multiply(f).mod(P),
            y = g.multiply(h).mod(P),
            z = f.multiply(g).mod(P),
            t = e.multiply(h).mod(P),
        )
    }

    private fun scalarMult(point: Point, scalar: BigInteger): Point {
        var res = ZERO_POINT
        var addend = point
        val bitLen = scalar.bitLength()
        for (i in 0 until bitLen) {
            if (scalar.testBit(i)) {
                res = pointAdd(res, addend)
            }
            addend = pointDouble(addend)
        }
        return res
    }

    private fun encodePoint(point: Point): ByteArray {
        val zInv = point.z.modPow(P_MINUS_2, P)
        val x = point.x.multiply(zInv).mod(P)
        val y = point.y.multiply(zInv).mod(P)
        val out = bigIntToLeBytes32(y)
        if (x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        }
        return out
    }

    private fun decodePoint(encoded: ByteArray): Point? {
        if (encoded.size != 32) return null
        val yBytes = encoded.copyOf()
        val xSign = (yBytes[31].toInt() ushr 7) and 1
        yBytes[31] = (yBytes[31].toInt() and 0x7F).toByte()
        val y = leBytesToBigInt(yBytes)
        if (y >= P) return null
        val x = recoverX(y, xSign) ?: return null
        return Point(x = x, y = y, z = BigInteger.ONE, t = x.multiply(y).mod(P))
    }

    private fun recoverX(y: BigInteger, sign: Int): BigInteger? {
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        val v3 = v.multiply(v).mod(P).multiply(v).mod(P)
        val v7 = v3.multiply(v3).mod(P).multiply(v).mod(P)
        var x = u.multiply(v3).mod(P)
            .multiply(u.multiply(v7).modPow(P_MINUS_5_DIV_8, P))
            .mod(P)
        val vx2 = v.multiply(x).mod(P).multiply(x).mod(P)
        if (vx2 != u) {
            if (vx2 == u.negate().mod(P)) {
                x = x.multiply(SQRT_M1).mod(P)
            } else {
                return null
            }
        }
        if (x == BigInteger.ZERO && sign == 1) {
            return null
        }
        if ((if (x.testBit(0)) 1 else 0) != sign) {
            x = P.subtract(x)
        }
        return x
    }

    private fun clampScalarBytes(bytes32: ByteArray): ByteArray {
        bytes32[0] = (bytes32[0].toInt() and 248).toByte()
        bytes32[31] = (bytes32[31].toInt() and 127).toByte()
        bytes32[31] = (bytes32[31].toInt() or 64).toByte()
        return bytes32
    }

    private fun clampScalar(bytes32: ByteArray): BigInteger {
        val clamped = clampScalarBytes(bytes32)
        return leBytesToBigInt(clamped).also { RelaisCryptoPrimitives.wipeBytes(clamped) }
    }

    private fun leBytesToBigInt(le: ByteArray): BigInteger {
        val be = ByteArray(le.size)
        for (i in le.indices) {
            be[i] = le[le.size - 1 - i]
        }
        return BigInteger(1, be)
    }

    private fun bigIntToLeBytes32(value: BigInteger): ByteArray {
        val be = value.toByteArray()
        val out = ByteArray(32)
        var idx = 0
        for (i in be.size - 1 downTo 0) {
            if (idx >= 32) break
            out[idx++] = be[i]
        }
        return out
    }

    private fun sha512(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-512")
        for (p in parts) {
            md.update(p)
        }
        return md.digest()
    }
}
