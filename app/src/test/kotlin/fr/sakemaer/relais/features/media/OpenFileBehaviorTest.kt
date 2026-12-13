package fr.sakemaer.relais.features.media

import fr.sakemaer.relais.features.media.data.RelaisMediaHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OpenFileBehaviorTest {

    @Test
    fun resolveOpenMimeType_prefersSpecificMimeAndInfersFromExtensionWithWildcardFallback() {
        assertEquals("application/pdf", RelaisMediaHelper.resolveOpenMimeType("doc.bin", "application/pdf"))
        assertEquals("application/pdf", RelaisMediaHelper.resolveOpenMimeType("report.pdf", "application/octet-stream"))
        assertEquals("text/plain", RelaisMediaHelper.resolveOpenMimeType("notes.txt", ""))
        assertEquals("image/jpeg", RelaisMediaHelper.resolveOpenMimeType("photo.jpg", "application/octet-stream"))
        assertEquals("video/mp4", RelaisMediaHelper.resolveOpenMimeType("clip.mp4", "application/octet-stream"))
        assertEquals("application/zip", RelaisMediaHelper.resolveOpenMimeType("bundle.zip", ""))
        assertEquals("*/*", RelaisMediaHelper.resolveOpenMimeType("custom.xyz", "application/octet-stream"))
    }

    @Test
    fun buildOpenExportFileName_sanitizesPathTraversalAndPreservesExtension() {
        assertEquals("open_abc_doc.pdf", RelaisMediaHelper.buildOpenExportFileName("../../secret/doc.pdf", "abc"))
        assertEquals("open_n1_file.bin", RelaisMediaHelper.buildOpenExportFileName("", "n1"))
    }

    @Test
    fun fileTapOpensExternallyAndLongPressDownloads() {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !File(dir, "app/build.gradle.kts").isFile) {
            dir = dir.parentFile
        }
        val repoRoot = dir!!
        val convSource = File(
            repoRoot,
            "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationScreen.kt",
        ).readText()
        val mediaContentSource = File(
            repoRoot,
            "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageMediaContent.kt",
        ).readText()

        assertTrue(convSource.contains("onSaveOrOpenFile = { onOpenFile(it) }"))
        assertTrue(mediaContentSource.contains("onLongClick = { onLongPress(message) }"))
    }
}
