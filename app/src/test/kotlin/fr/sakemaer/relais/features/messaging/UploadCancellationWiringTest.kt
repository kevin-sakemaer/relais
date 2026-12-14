package fr.sakemaer.relais.features.messaging

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UploadCancellationWiringTest {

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
    fun androidUploadCancellationWiredAcrossServiceDbUiAndStrings() {
        val root = findRepoRoot()
        val dispatcherSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundDispatcher.kt").readText()
        val gatewaySrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundGateway.kt").readText()
        val daoSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/db/MessagesAndQueueDao.kt").readText()
        val repoSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/repository/RelaisMessagingQueryRepository.kt").readText()
        val bubbleSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageBubble.kt").readText()
        val sheetSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageActionsSheet.kt").readText()
        val screenSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationScreen.kt").readText()
        val hostSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisConversationHost.kt").readText()
        val enStrings = File(root, "app/src/main/res/values/strings.xml").readText()
        val frStrings = File(root, "app/src/main/res/values-fr/strings.xml").readText()

        assertTrue(dispatcherSrc.contains("fun cancelOutboundUpload(") && dispatcherSrc.contains("fun prepareRetry(") && dispatcherSrc.contains("transferRegistry.runCancellable("))
        assertTrue(gatewaySrc.contains("fun cancelOutboundUpload(") && gatewaySrc.contains("fun retryFailedMessage("))
        assertTrue(daoSrc.contains("fun removeQueueItemsForMessage("))
        assertTrue(repoSrc.contains("outboundGateway.cancelOutboundUpload(messageHash)"))
        assertTrue(bubbleSrc.contains("onCancelUpload(message)") && bubbleSrc.contains("action_cancel_upload"))
        assertTrue(!bubbleSrc.contains("action_retry") && !bubbleSrc.contains("onRetry"))
        assertTrue(sheetSrc.contains("onRetry:") && sheetSrc.contains("R.string.action_retry") && sheetSrc.contains("Icons.Default.Refresh"))
        assertTrue(screenSrc.contains("onCancelUpload: (MessageModel) -> Unit") && screenSrc.contains("MessageUploadPolicy.canRetryFailedMessage("))
        assertTrue(hostSrc.contains("outboundGateway.cancelOutboundUpload(msg.messageHash)") && hostSrc.contains("outboundGateway.retryFailedMessage(msg.messageHash)"))
        assertTrue(enStrings.contains("name=\"action_cancel_upload\"") && enStrings.contains("name=\"action_retry\""))
        assertTrue(frStrings.contains("name=\"action_cancel_upload\"") && frStrings.contains("name=\"action_retry\""))
    }
}
