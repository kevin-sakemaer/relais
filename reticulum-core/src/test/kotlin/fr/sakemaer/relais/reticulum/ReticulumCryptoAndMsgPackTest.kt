package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.Ed25519
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.crypto.RnsToken
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReticulumCryptoAndMsgPackTest {

    @Test
    fun ed25519_matchesRfc8032Section71Vectors() {
        // RFC 8032 Test 1 (empty message)
        val seed1 = RelaisCryptoPrimitives.hexToBytes(
            "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60",
        )
        val expectedPub1 = RelaisCryptoPrimitives.hexToBytes(
            "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
        )
        val expectedSig1 = RelaisCryptoPrimitives.hexToBytes(
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
        )
        val pub1 = Ed25519.publicKeyFromSeed(seed1)
        assertArrayEquals(expectedPub1, pub1)
        val sig1 = Ed25519.sign(seed1, ByteArray(0))
        assertArrayEquals(expectedSig1, sig1)
        assertTrue(Ed25519.verify(pub1, ByteArray(0), sig1))

        // Tampered message & tampered signature must fail
        assertFalse(Ed25519.verify(pub1, byteArrayOf(0x01), sig1))
        val badSig = sig1.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertFalse(Ed25519.verify(pub1, ByteArray(0), badSig))

        // RFC 8032 Test 2 (1-byte message 0x72)
        val seed2 = RelaisCryptoPrimitives.hexToBytes(
            "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb",
        )
        val expectedPub2 = RelaisCryptoPrimitives.hexToBytes(
            "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c",
        )
        val expectedSig2 = RelaisCryptoPrimitives.hexToBytes(
            "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da" +
                "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00",
        )
        val pub2 = Ed25519.publicKeyFromSeed(seed2)
        assertArrayEquals(expectedPub2, pub2)
        val sig2 = Ed25519.sign(seed2, byteArrayOf(0x72))
        assertArrayEquals(expectedSig2, sig2)
        assertTrue(Ed25519.verify(pub2, byteArrayOf(0x72), sig2))
    }

    @Test
    fun rnsToken_encryptDecryptAndRejectTampering() {
        val key64 = RelaisCryptoPrimitives.randomBytes(64)
        val msg = "Relais Reticulum Token Payload".toByteArray(Charsets.UTF_8)
        val tok = RnsToken.encrypt(key64, msg)
        assertArrayEquals(msg, RnsToken.decrypt(key64, tok))

        val tampered = tok.copyOf().also { it[tok.size - 1] = (it[tok.size - 1].toInt() xor 0xFF).toByte() }
        assertNull(RnsToken.decrypt(key64, tampered))

        val key32 = RelaisCryptoPrimitives.randomBytes(32)
        val tok128 = RnsToken.encrypt(key32, msg)
        assertArrayEquals(msg, RnsToken.decrypt(key32, tok128))
    }

    @Test
    fun rnsIdentity_asymmetricEncryptionRatchetAndPassphraseBackup() {
        val id = RnsIdentity.generate()
        val pubOnly = RnsIdentity.fromPublicKey(id.publicKey)
        assertEquals(id.hexHash, pubOnly.hexHash)
        assertFalse(pubOnly.hasPrivateKey)

        val plain = "Secret LXMF content".toByteArray(Charsets.UTF_8)
        val ctStatic = pubOnly.encrypt(plain)
        assertArrayEquals(plain, id.decrypt(ctStatic))

        val (rPriv, rPub) = RnsIdentity.computeRatchetKeyPair()
        val ctRatchet = pubOnly.encrypt(plain, ratchetPublic32 = rPub)
        assertNull(id.decrypt(ctRatchet))
        assertArrayEquals(plain, id.decrypt(ctRatchet, ratchetPrivateKeys = listOf(rPriv)))

        // Passphrase encrypted export & import
        val pass = "correct-horse-battery-staple".toCharArray()
        val exported = id.exportEncrypted(pass, iterations = 10_000)
        assertTrue(RnsIdentity.isEncryptedBackupBlob(exported))
        val restored = RnsIdentity.importEncrypted(exported, "correct-horse-battery-staple".toCharArray())
        assertEquals(id.hexHash, restored.hexHash)
        assertArrayEquals(id.getPrivateKeyBytes(), restored.getPrivateKeyBytes())

        // Raw 64-byte migration
        val rawRestored = RnsIdentity.fromPrivateKey(id.getPrivateKeyBytes())
        assertEquals(id.hexHash, rawRestored.hexHash)
    }

    @Test
    fun minimalMsgPack_roundTripsNestedMixedTypes() {
        val sample = linkedMapOf<Any, Any?>(
            0x01 to 1700000000L,
            0x02 to listOf(-42L, 3.14159, "tactical", byteArrayOf(1, 2, 3, 4), true, null),
            "meta" to mapOf("hops" to 3L, "neg" to -50000L),
        )
        val packed = MinimalMsgPack.pack(sample)
        val unpacked = MinimalMsgPack.unpack(packed) as Map<*, *>
        assertEquals(1700000000L, unpacked[1L])
        val arr = unpacked[2L] as List<*>
        assertEquals(-42L, arr[0])
        assertEquals(3.14159, arr[1] as Double, 1e-6)
        assertEquals("tactical", arr[2])
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), arr[3] as ByteArray)
        assertEquals(true, arr[4])
        assertNull(arr[5])
        val meta = unpacked["meta"] as Map<*, *>
        assertEquals(3L, meta["hops"])
        assertEquals(-50000L, meta["neg"])
    }
}
