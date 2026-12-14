package fr.sakemaer.relais.reticulum.crypto

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * Optional hardware/native JCA (`Ed25519`) accelerator verified at runtime against RFC 8032.
 * Returns `null` / `false` cleanly on runtimes without JCA `Ed25519` (e.g. Android API 26-32),
 * where [Ed25519] falls back seamlessly to its pure-Kotlin RFC 8032 engine.
 */
object Ed25519JcaAccelerator {

    private val PKCS8_PREFIX: ByteArray = RelaisCryptoPrimitives.hexToBytes("302e020100300506032b657004220420")
    private val X509_PREFIX: ByteArray = RelaisCryptoPrimitives.hexToBytes("302a300506032b6570032100")

    private val keyFactoryTl = ThreadLocal<KeyFactory?>()
    private val signatureTl = ThreadLocal<Signature?>()

    val isAvailable: Boolean by lazy {
        runCatching {
            val seed = RelaisCryptoPrimitives.hexToBytes("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
            val pub = RelaisCryptoPrimitives.hexToBytes("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
            val expected = RelaisCryptoPrimitives.hexToBytes(
                "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                    "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
            )
            val privKey = buildPrivateKey(seed)
            val pubKey = buildPublicKey(pub)
            val gotSig = rawSign(privKey, arrayOf(ByteArray(0)))
            val badSig = expected.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
            gotSig.contentEquals(expected) &&
                rawVerify(pubKey, expected, arrayOf(ByteArray(0))) &&
                !rawVerify(pubKey, badSig, arrayOf(ByteArray(0)))
        }.getOrDefault(false)
    }

    fun createPrivateKey(seed32: ByteArray): PrivateKey? {
        if (!isAvailable || seed32.size != Ed25519.SEED_BYTES) return null
        return runCatching { buildPrivateKey(seed32) }.getOrNull()
    }

    fun createPublicKey(pub32: ByteArray): PublicKey? {
        if (!isAvailable || pub32.size != Ed25519.PUBLIC_KEY_BYTES) return null
        return runCatching { buildPublicKey(pub32) }.getOrNull()
    }

    fun sign(privateKey: PrivateKey, vararg parts: ByteArray): ByteArray? {
        if (!isAvailable) return null
        return runCatching { rawSign(privateKey, parts) }.getOrNull()
    }

    fun verify(publicKey: PublicKey, signature64: ByteArray, vararg parts: ByteArray): Boolean? {
        if (!isAvailable || signature64.size != Ed25519.SIGNATURE_BYTES) return null
        return runCatching { rawVerify(publicKey, signature64, parts) }.getOrNull()
    }

    fun verifySliceParts(
        publicKey: PublicKey,
        signature64: ByteArray,
        prefix1: ByteArray,
        prefix2: ByteArray,
        sliceBuf: ByteArray,
        sliceOff: Int,
        sliceLen: Int,
        suffix: ByteArray,
    ): Boolean? {
        if (!isAvailable || signature64.size != Ed25519.SIGNATURE_BYTES) return null
        return runCatching {
            val s = getSignature()
            s.initVerify(publicKey)
            s.update(prefix1)
            s.update(prefix2)
            s.update(sliceBuf, sliceOff, sliceLen)
            s.update(suffix)
            s.verify(signature64)
        }.getOrNull()
    }

    private fun getKeyFactory(): KeyFactory {
        keyFactoryTl.get()?.let { return it }
        return KeyFactory.getInstance("Ed25519").also { keyFactoryTl.set(it) }
    }

    private fun getSignature(): Signature {
        signatureTl.get()?.let { return it }
        return Signature.getInstance("Ed25519").also { signatureTl.set(it) }
    }

    private fun buildPrivateKey(seed32: ByteArray): PrivateKey {
        val pkcs8 = ByteArray(PKCS8_PREFIX.size + seed32.size)
        return try {
            System.arraycopy(PKCS8_PREFIX, 0, pkcs8, 0, PKCS8_PREFIX.size)
            System.arraycopy(seed32, 0, pkcs8, PKCS8_PREFIX.size, seed32.size)
            getKeyFactory().generatePrivate(PKCS8EncodedKeySpec(pkcs8))
        } finally {
            RelaisCryptoPrimitives.wipeBytes(pkcs8)
        }
    }

    private fun buildPublicKey(pub32: ByteArray): PublicKey {
        val x509 = ByteArray(X509_PREFIX.size + pub32.size)
        System.arraycopy(X509_PREFIX, 0, x509, 0, X509_PREFIX.size)
        System.arraycopy(pub32, 0, x509, X509_PREFIX.size, pub32.size)
        return getKeyFactory().generatePublic(X509EncodedKeySpec(x509))
    }

    private fun rawSign(privateKey: PrivateKey, parts: Array<out ByteArray>): ByteArray {
        val s = getSignature()
        s.initSign(privateKey)
        for (p in parts) s.update(p)
        return s.sign()
    }

    private fun rawVerify(publicKey: PublicKey, signature64: ByteArray, parts: Array<out ByteArray>): Boolean {
        val s = getSignature()
        s.initVerify(publicKey)
        for (p in parts) s.update(p)
        return s.verify(signature64)
    }
}
