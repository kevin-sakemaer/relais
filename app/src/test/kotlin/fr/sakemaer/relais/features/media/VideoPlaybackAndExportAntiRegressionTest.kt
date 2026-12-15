package fr.sakemaer.relais.features.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VideoPlaybackAndExportAntiRegressionTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun androidVideoPlayerUsesTextureViewErrorFallbackAndLifecycleHooks() {
        val root = findRepoRoot()
        val layout = File(root, "app/src/main/res/layout/relais_video_player_view.xml")
        assertTrue("relais_video_player_view.xml must exist", layout.isFile)
        val layoutXml = layout.readText()
        assertTrue(layoutXml.contains("androidx.media3.ui.PlayerView"))
        assertTrue(layoutXml.contains("""app:surface_type="texture_view""""))
        assertTrue(layoutXml.contains("""app:shutter_background_color="@android:color/transparent""""))

        val dialogSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/media/presentation/VideoPlayerDialog.kt").readText()
        assertTrue(dialogSrc.contains("R.layout.relais_video_player_view"))
        assertTrue(dialogSrc.contains("onPlayerError"))
        assertTrue(dialogSrc.contains("LifecycleEventObserver"))
        assertTrue(dialogSrc.contains("attachmentReader.openAttachment("))
        assertTrue(dialogSrc.contains("decorFitsSystemWindows = false"))
        assertTrue(
            "VideoPlayerDialog must snapshot tempFile into an immutable local val for DisposableEffect cleanup",
            dialogSrc.contains("val activeFile = tempFile") && dialogSrc.contains("activeFile?.delete()"),
        )
        assertFalse(
            "DisposableEffect must not read mutable tempFile delegate during onDispose",
            dialogSrc.contains("tempFile?.delete()"),
        )
        assertTrue(dialogSrc.contains("ForceLightSystemBarIconsEffect"))

        val lightboxSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/media/presentation/ImageLightboxDialog.kt").readText()
        assertTrue(lightboxSrc.contains("ForceLightSystemBarIconsEffect"))
        assertTrue(lightboxSrc.contains("decorFitsSystemWindows = false"))
        assertTrue(lightboxSrc.contains("statusBarsPadding()") && lightboxSrc.contains("displayCutoutPadding()"))

        val mediaSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageMediaContent.kt").readText()
        assertTrue(mediaSrc.contains("ContentScale.Fit"))
        assertFalse(mediaSrc.contains("ContentScale.Crop"))

        val adapterSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/media/data/RelaisAttachmentMediaAdapter.kt").readText()
        assertTrue("Thumbnail extractor must stream via exportDecryptedToTempFile", adapterSrc.contains("exportDecryptedToTempFile("))
    }
}
