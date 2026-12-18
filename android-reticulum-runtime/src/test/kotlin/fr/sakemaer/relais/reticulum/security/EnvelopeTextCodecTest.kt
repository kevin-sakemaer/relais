package fr.sakemaer.relais.reticulum.security

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EnvelopeTextCodecTest {

    @Test
    fun encryptAndDecryptEnvelopeRoundTripsUtf8JsonAndEmptyString() {
        val dek = RelaisCryptoPrimitives.randomBytes(32)
        assertEquals("", EnvelopeTextVault.encryptEnvelope(dek, ""))

        val samples = listOf(
            "Hello Reticulum mesh",
            "Été à Paris 🚀📞 — visio prête !",
            """{"lat":48.8566,"lon":2.3522,"live":true}""",
        )
        for (plain in samples) {
            val enc = EnvelopeTextVault.encryptEnvelope(dek, plain)
            assertTrue(enc.startsWith(EnvelopeTextVault.ENVELOPE_PREFIX))
            assertEquals(plain, EnvelopeTextVault.decryptEnvelope(dek, enc))
        }
    }

    @Test
    fun tamperedPayloadWrongKeyAndLegacyPrefixDetectionBehaveSafely() {
        val dek = RelaisCryptoPrimitives.randomBytes(32)
        val otherDek = RelaisCryptoPrimitives.randomBytes(32)
        val enc = EnvelopeTextVault.encryptEnvelope(dek, "Secret message")

        assertNull(EnvelopeTextVault.decryptEnvelope(otherDek, enc))
        assertNull(EnvelopeTextVault.decryptEnvelope(dek, "plain"))
        assertNull(EnvelopeTextVault.decryptEnvelope(dek, "${EnvelopeTextVault.ENVELOPE_PREFIX}!!!"))

        val tampered = enc.dropLast(2) + "AA"
        assertNull(EnvelopeTextVault.decryptEnvelope(dek, tampered))

        assertTrue(EnvelopeTextVault.isLegacyKeystoreCiphertext("${AndroidKeystoreVault.PREFIX}abc"))
        assertTrue(EnvelopeTextVault.isLegacyKeystoreCiphertext("${AndroidKeystoreVault.SPOOL_PREFIX}xyz"))
        assertFalse(EnvelopeTextVault.isLegacyKeystoreCiphertext(enc))
        assertFalse(EnvelopeTextVault.isLegacyKeystoreCiphertext(""))
        assertFalse(EnvelopeTextVault.isLegacyKeystoreCiphertext(null))
        assertFalse(EnvelopeTextVault.isLegacyKeystoreCiphertext("plaintext"))
    }

    @Test
    fun batch250MessagesEncryptAndDecryptFast() {
        val dek = RelaisCryptoPrimitives.randomBytes(32)
        val startNs = System.nanoTime()
        val encrypted = (0 until 250).map { i ->
            EnvelopeTextVault.encryptEnvelope(dek, "Message #$i with realistic payload length for timeline test")
        }
        val decrypted = encrypted.map { EnvelopeTextVault.decryptEnvelope(dek, it) }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        assertEquals(250, decrypted.size)
        assertEquals("Message #0 with realistic payload length for timeline test", decrypted.first())
        assertTrue(elapsedMs < 500L, "Expected 250 envelope encrypt+decrypt ops < 500 ms, took ${elapsedMs} ms")
    }
}
