package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.crypto.Ed25519
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsResourceConstants
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxmfLargeFileAttachmentTest {

    @Test
    fun largeFileExceeding8MbEncodesPacksUnpacksAndDecodesCleanly() {
        val alice = RnsIdentity.generate()
        val bob = RnsIdentity.generate()
        val aliceDest = RnsDestination.destinationHash(alice, "lxmf", "delivery")
        val bobDest = RnsDestination.destinationHash(bob, "lxmf", "delivery")

        val largeApkBytes = ByteArray(10 * 1024 * 1024) { ((it * 17 + 3) % 251).toByte() }
        val fields = LxmfAttachmentsCodec.encodeFields(
            files = listOf(LxmfAttachmentsCodec.FileAttachment("Relais-0.2.4.apk", largeApkBytes)),
        )
        val msg = LxmfMessage(
            destinationHash = bobDest,
            sourceHash = aliceDest,
            timestampSeconds = 1_765_000_000.0,
            title = "",
            content = "",
            fields = fields,
        )
        val packed = LxmfCodec.packDirect(msg, alice)
        assertTrue(packed.opportunisticSize > 10 * 1024 * 1024)
        assertEquals(packed.fullBytes.size - 16, packed.opportunisticSize)

        val unpacked = LxmfCodec.unpackDirect(packed.fullBytes) { src ->
            if (src.contentEquals(aliceDest)) alice else null
        }
        assertNotNull(unpacked)
        assertTrue("Signature should validate after pack/unpack", unpacked!!.signatureValid)
        assertArrayEquals(packed.messageHash, unpacked.messageHash)

        val decodedAtt = LxmfAttachmentsCodec.decodeFields(unpacked.fields)
        assertEquals(1, decodedAtt.files.size)
        assertEquals("Relais-0.2.4.apk", decodedAtt.files[0].fileName)
        assertArrayEquals(largeApkBytes, decodedAtt.files[0].bytes)
    }

    @Test
    fun attachmentLimitsAndApkMimeClassificationMatchSpec() {
        assertTrue(LxmfAttachmentsCodec.MAX_FILE_ATTACHMENT_BYTES >= 64 * 1024 * 1024)
        assertTrue(LxmfAttachmentsCodec.MAX_FILE_ATTACHMENT_BYTES < RnsResourceConstants.MAX_SPLIT_TOTAL_BYTES)
        assertEquals(
            "application/vnd.android.package-archive",
            LxmfAttachmentsCodec.guessMimeForFileName("Relais-0.2.4.apk"),
        )

        var threwOnImage = false
        try {
            LxmfAttachmentsCodec.encodeFields(
                image = LxmfAttachmentsCodec.ImageAttachment(
                    formatExt = "jpg",
                    bytes = ByteArray(LxmfAttachmentsCodec.MAX_ATTACHMENT_BYTES + 1),
                ),
            )
        } catch (_: IllegalArgumentException) {
            threwOnImage = true
        }
        assertTrue("Images must remain capped at MAX_ATTACHMENT_BYTES", threwOnImage)
    }

    @Test
    fun streamingEd25519MatchesLegacyAndWorksWithStampedLxmf() {
        val alice = RnsIdentity.generate()
        val bob = RnsIdentity.generate()
        val aliceDest = RnsDestination.destinationHash(alice, "lxmf", "delivery")
        val bobDest = RnsDestination.destinationHash(bob, "lxmf", "delivery")

        val p1 = "hello-".toByteArray(Charsets.UTF_8)
        val p2 = "reticulum".toByteArray(Charsets.UTF_8)
        val combined = p1 + p2
        val sigLegacy = alice.sign(combined)
        val sigParts = alice.signParts(p1, p2)
        assertArrayEquals(sigLegacy, sigParts)
        assertTrue(Ed25519.verify(alice.ed25519Public32, combined, sigParts))
        assertTrue(Ed25519.verifyParts(alice.ed25519Public32, sigParts, p1, p2))

        val stampedMsg = LxmfMessage(
            destinationHash = bobDest,
            sourceHash = aliceDest,
            timestampSeconds = 1_765_000_123.0,
            title = "Titre",
            content = "Corps",
            fields = emptyMap(),
            stamp = ByteArray(32) { 0x42 },
        )
        val packed = LxmfCodec.packDirect(stampedMsg, alice)
        val unpacked = LxmfCodec.unpackDirect(packed.fullBytes) { src ->
            if (src.contentEquals(aliceDest)) alice else null
        }
        assertNotNull(unpacked)
        assertTrue(unpacked!!.signatureValid)
        assertNotNull(unpacked.stamp)
    }

    @Test
    fun minimalMsgPackExactPreallocationHandlesAllTypesAndUtf8() {
        val sample: Map<Any?, Any?> = linkedMapOf(
            "text" to "Relais 🚀 café résumé",
            "null" to null,
            "boolT" to true,
            "boolF" to false,
            "ints" to listOf(
                0,
                127,
                -1,
                -32,
                200,
                50_000,
                4_000_000_000L,
                Long.MAX_VALUE,
                -100,
                -10_000,
                -100_000,
                Long.MIN_VALUE,
            ),
            "float" to 1.5f,
            "double" to 3.1415926535,
            "bin" to ByteArray(2_000_000) { (it and 0xFF).toByte() },
        )
        val packed = MinimalMsgPack.pack(sample)
        val unpacked = MinimalMsgPack.unpack(packed) as Map<*, *>
        assertEquals("Relais 🚀 café résumé", unpacked["text"])
        assertEquals(2_000_000, (unpacked["bin"] as ByteArray).size)
    }
}
