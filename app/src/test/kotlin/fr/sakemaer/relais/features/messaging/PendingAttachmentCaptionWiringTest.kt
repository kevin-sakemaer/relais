package fr.sakemaer.relais.features.messaging

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PendingAttachmentCaptionWiringTest {

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(5) {
            if (dir != null && File(dir, "relais-shared").isDirectory) return dir!!
            dir = dir?.parentFile
        }
        error("Could not locate repository root")
    }

    @Test
    fun androidAndSharedStagingBannerSupportCaptionsOptionCPreviewAndTopRightRemove() {
        val root = resolveRepoRoot()
        val bannerSrc = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/components/SharedPendingAttachmentBanner.kt").readText()
        val sharedComposerSrc = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/SharedConversationComposer.kt").readText()
        val composerSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ComposerBar.kt").readText()
        val convScreenSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationScreen.kt").readText()
        val hostSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisConversationHost.kt").readText()
        val mainSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/RelaisMainActivity.kt").readText()
        val pickerSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisMediaPickerHelper.kt").readText()
        val gatewaySrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundGateway.kt").readText()
        val storeSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/PendingAndroidAttachmentStore.kt").readText()

        assertTrue(bannerSrc.contains("Alignment.TopEnd"))
        assertTrue(bannerSrc.contains("Icons.Default.Close"))
        assertTrue(bannerSrc.contains("""tr("action_remove_attachment")"""))
        assertTrue(bannerSrc.contains("fun SharedPendingImagePreviewDialog("))
        assertTrue(bannerSrc.contains("pending_attachment_preview"))

        assertTrue(sharedComposerSrc.contains("SharedPendingAttachmentBanner("))
        assertTrue(sharedComposerSrc.contains("SharedPendingImagePreviewDialog("))
        assertTrue(sharedComposerSrc.contains("composer_caption_hint"))

        assertTrue(composerSrc.contains("SharedPendingAttachmentBanner("))
        assertTrue(composerSrc.contains("SharedPendingImagePreviewDialog("))
        assertTrue(composerSrc.contains("ForceLightSystemBarIconsEffect("))
        assertTrue(composerSrc.contains("R.string.composer_caption_hint"))
        assertTrue(composerSrc.contains("PendingAttachmentPolicy.canSendComposer("))

        assertTrue(convScreenSrc.contains("PendingAttachmentPolicy.resolveCaptionToSend("))
        assertTrue(hostSrc.contains("PendingAndroidAttachmentStore.byConversation"))
        assertTrue(hostSrc.contains("PendingAndroidAttachmentStore.dispatchIfStaged("))
        assertTrue(mainSrc.contains("PendingAndroidAttachmentStore.stageFromUri("))
        assertFalse(mainSrc.contains("private fun processMediaUri("))

        val sendMediaFn = gatewaySrc.substringAfter("fun sendMediaMessage(").substringBefore("internal fun sendForwardedMessage(")
        assertTrue(sendMediaFn.contains("caption: String"))
        assertTrue(sendMediaFn.contains("replyToHash: String"))
        assertTrue(sendMediaFn.contains("replyQuote: String"))

        assertTrue(pickerSrc.contains("caption: String = \"\""))
        assertTrue(pickerSrc.contains("replyToHash: String = \"\""))
        assertTrue(pickerSrc.contains("replyQuote: String = \"\""))
        assertTrue(storeSrc.contains("PendingAttachmentPolicy.classifyKind("))
    }
}
