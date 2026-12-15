package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.desktop.audio.DesktopCallRinger
import fr.sakemaer.relais.desktop.engine.DesktopUiState
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DesktopCallRingingAndDraftPersistenceTest {

    @Test
    fun draftAndReplyTargetSurviveUnmountingDuringIncomingCall() {
        val peerDest = "11".repeat(16)
        val myDest = "22".repeat(16)
        val msg = SharedMessage(
            messageHash = "m1",
            conversationId = peerDest,
            isGroup = false,
            senderDestHash = peerDest,
            outgoing = false,
            body = "Can we talk?",
            kind = SharedMessageKind.TEXT,
            deliveryState = SharedDeliveryState.DELIVERED,
            timestampMs = 1_734_100_000_000L,
        )

        var uiState by mutableStateOf(DesktopUiState())
        var inCall by mutableStateOf(false)

        DesktopComposeUiTest(width = 800, height = 640, density = Density(1f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (!inCall) {
                            SharedConversationPane(
                                conversationId = peerDest,
                                title = "Alice",
                                isGroup = false,
                                isSelfNote = false,
                                routeSummary = null,
                                isSharingLiveLocation = false,
                                messages = listOf(msg),
                                myDestHash = myDest,
                                senderNameResolver = { "Alice" },
                                typingSummary = null,
                                playingMessageHash = null,
                                isRecordingVoice = false,
                                imageLoader = { null },
                                onStartCall = null,
                                onOpenInfo = {},
                                onSendText = { _, _ -> },
                                onTypingChanged = {},
                                onAttachFile = {},
                                onToggleVoiceRecord = {},
                                onToggleVoicePlay = {},
                                onOpenImage = {},
                                onOpenAttachment = {},
                                onSaveAttachment = {},
                                onOpenLocation = {},
                                onAddSharedContact = {},
                                onReact = { _, _ -> },
                                onCopyText = {},
                                onDeleteMessage = {},
                                draft = uiState.draftsByConversation[peerDest].orEmpty(),
                                onDraftChange = { uiState = uiState.withDraft(peerDest, it) },
                                replyTarget = uiState.replyTargetsByConversation[peerDest],
                                onReplyTargetChange = { uiState = uiState.withReplyTarget(peerDest, it) },
                            )
                        } else {
                            Surface(modifier = Modifier.fillMaxSize()) {
                                androidx.compose.material3.Text("Incoming call screen")
                            }
                        }
                    }
                }
            }
            waitForIdle()

            uiState = uiState.withReplyTarget(peerDest, msg)
            onNode(hasSetTextAction()).performTextInput("Draft before call")
            waitForIdle()
            assertEquals("Draft before call", uiState.draftsByConversation[peerDest])

            // Incoming call replaces conversation pane; returning afterward must restore both draft and reply target.
            inCall = true
            waitForIdle()
            onNodeWithText("Incoming call screen").assertExists()

            inCall = false
            waitForIdle()
            onNodeWithText("Draft before call").assertExists()
            assertEquals("m1", uiState.replyTargetsByConversation[peerDest]?.messageHash)

            uiState = uiState.withDraft(peerDest, "").withReplyTarget(peerDest, null)
            assertNull(uiState.draftsByConversation[peerDest])
            assertNull(uiState.replyTargetsByConversation[peerDest])
        }

        // Verify ringer handles headless systems gracefully without leaking ringing state.
        val ringer = DesktopCallRinger(lineOpener = { null })
        ringer.start()
        Thread.sleep(50)
        assertFalse(ringer.isRinging)
        ringer.stop()
        assertTrue(!ringer.isRinging)
    }
}
