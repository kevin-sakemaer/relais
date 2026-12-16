package fr.sakemaer.relais.features.media

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VideoPreviewPrecomputeWiringTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app").isDirectory) return dir
            dir = dir.parentFile
        }
        error("Unable to resolve repo root")
    }

    @Test
    fun androidInboundOutboundForwarderBackfillAndUiWirePrecomputedVideoPreviews() {
        val root = findRepoRoot()
        val vaultSrc = File(root, "android-reticulum-runtime/src/main/kotlin/fr/sakemaer/relais/reticulum/security/EncryptedAttachmentVault.kt").readText()
        val extractorSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/media/data/RelaisVideoPreviewExtractor.kt").readText()
        val adapterSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/media/data/RelaisAttachmentMediaAdapter.kt").readText()
        val inboundSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/repository/RelaisInboundStorageAdapter.kt").readText()
        val pickerSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisMediaPickerHelper.kt").readText()
        val forwarderSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisMessageForwarder.kt").readText()
        val serviceSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisNodeService.kt").readText()
        val mediaContentSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageMediaContent.kt").readText()

        assertTrue(vaultSrc.contains("fun storeThumbnailBytes(") && vaultSrc.contains("fun readThumbnailBytes("))
        assertTrue(vaultSrc.contains(".thumb"))
        assertTrue(extractorSrc.contains("METADATA_KEY_VIDEO_ROTATION") && extractorSrc.contains("backfillMissingVideoPreviews("))
        val extractBody = adapterSrc.substringAfter("fun extractVideoThumbnailBytes")
        assertTrue(extractBody.contains("readThumbnailBytes(") && extractBody.indexOf("readThumbnailBytes(") < extractBody.indexOf("exportDecryptedToTempFile("))
        assertTrue(inboundSrc.contains("RelaisVideoPreviewExtractor.extractFromFile(") && inboundSrc.contains("storeThumbnailBytes("))
        assertTrue(pickerSrc.contains("MediaPreviewMetadata.encode(") && pickerSrc.contains("storeThumbnailBytes("))
        assertTrue(forwarderSrc.contains("MediaPreviewMetadata.sanitizeForForward("))
        assertTrue(serviceSrc.contains("backfillMissingVideoPreviews("))
        assertTrue(mediaContentSrc.contains("MediaPreviewMetadata.parse("))
    }
}
