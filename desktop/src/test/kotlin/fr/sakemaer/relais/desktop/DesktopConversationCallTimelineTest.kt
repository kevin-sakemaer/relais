package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationCallEvent
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.shared.core.SharedChangelog
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.components.SharedChangelogCard
import fr.sakemaer.relais.shared.ui.components.SharedConversationCallBannerState
import fr.sakemaer.relais.shared.ui.components.formatConversationDateLabel
import fr.sakemaer.relais.shared.ui.components.localCalendarDayOf
import fr.sakemaer.relais.shared.ui.screens.SharedChangelogScreen
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalTestApi::class)
class DesktopConversationCallTimelineTest {

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "relais-shared").isDirectory) return dir
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun androidAndDesktopScreensWireInlineConversationCallEvents() {
        val root = resolveRepoRoot()
        val sharedPane = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/SharedConversationPane.kt").readText()
        val androidScreen = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationScreen.kt").readText()
        assertTrue(sharedPane.contains("SharedConversationCallEventRow("))
        assertTrue(sharedPane.contains("ConversationTimelinePolicy.buildReversedTimeline("))
        assertTrue(androidScreen.contains("SharedConversationCallEventRow("))
        assertTrue(androidScreen.contains("ConversationTimelinePolicy.buildReversedTimeline("))
    }

    @Test
    fun rendersInterleavedMessagesAndCallsWithTimeAndDuration() {
        val peerDest = "44".repeat(16)
        val now = System.currentTimeMillis()
        val messages = listOf(
            SharedMessage(
                messageHash = "m_old",
                conversationId = peerDest,
                isGroup = false,
                senderDestHash = peerDest,
                outgoing = false,
                body = "Before call message",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = now - 600_000L,
            ),
            SharedMessage(
                messageHash = "m_new",
                conversationId = peerDest,
                isGroup = false,
                senderDestHash = "00".repeat(16),
                outgoing = true,
                body = "After call message",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = now - 60_000L,
                peerReadAtMs = now - 50_000L,
            ),
        )
        val calls = listOf(
            ConversationCallEvent(
                id = 1L,
                direction = CallHistoryRecordPolicy.DIR_INCOMING,
                startedAtMs = now - 400_000L,
                durationSec = 135,
                hasVideo = true,
            ),
            ConversationCallEvent(
                id = 2L,
                direction = CallHistoryRecordPolicy.DIR_MISSED,
                startedAtMs = now - 300_000L,
                durationSec = 0,
                hasVideo = false,
            ),
            ConversationCallEvent(
                id = 3L,
                direction = CallHistoryRecordPolicy.DIR_OUTGOING,
                startedAtMs = now - 180_000L,
                durationSec = 0,
                hasVideo = false,
            ),
        )

        DesktopComposeUiTest(width = 960, height = 1600, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = peerDest,
                            title = "Bob",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = "Wi-Fi · 1 hop",
                            isSharingLiveLocation = false,
                            messages = messages,
                            callEvents = calls,
                            senderNameResolver = { "Bob" },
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
                        )
                    }
                }
            }
            waitForIdle()
            val yOld = onNodeWithText("Before call message").assertExists().getUnclippedBoundsInRoot().top
            val yVideoIn = onNodeWithText("Incoming video call").assertExists().getUnclippedBoundsInRoot().top
            val yVoiceMissed = onNodeWithText("Missed voice call").assertExists().getUnclippedBoundsInRoot().top
            val yVoiceOut = onNodeWithText("Outgoing voice call").assertExists().getUnclippedBoundsInRoot().top
            val yNew = onNodeWithText("After call message").assertExists().getUnclippedBoundsInRoot().top
            assertTrue("Expected chronological order top-to-bottom", yOld < yVideoIn && yVideoIn < yVoiceMissed && yVoiceMissed < yVoiceOut && yVoiceOut < yNew)
            onNodeWithText("2:15", substring = true).assertExists()
            onNodeWithText("No answer", substring = true).assertExists()
        }
    }

    @Test
    fun rendersCallsOnlyConversationWithoutEmptyPlaceholder() {
        val peerDest = "55".repeat(16)
        val now = System.currentTimeMillis()
        val calls = listOf(
            ConversationCallEvent(
                id = 9L,
                direction = CallHistoryRecordPolicy.DIR_OUTGOING,
                startedAtMs = now - 120_000L,
                durationSec = 42,
                hasVideo = true,
            ),
        )

        DesktopComposeUiTest(width = 960, height = 720, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "fr") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = peerDest,
                            title = "Alice",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = null,
                            isSharingLiveLocation = false,
                            messages = emptyList(),
                            callEvents = calls,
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
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Appel vidéo sortant").assertExists()
            onNodeWithText("0:42", substring = true).assertExists()
            onNodeWithText("Aucune conversation").assertDoesNotExist()
        }
    }

    @Test
    fun rendersDayDividersActiveCallBannerAndDisablesCallButtonsWhenCallActive() {
        val peerDest = "66".repeat(16)
        val dayMs = 86_400_000L
        val now = System.currentTimeMillis()
        val threeDaysAgoTs = now - 3L * dayMs
        val expectedWeekday = formatConversationDateLabel(
            day = localCalendarDayOf(threeDaysAgoTs),
            today = localCalendarDayOf(now),
            todayLabel = "Today",
            yesterdayLabel = "Yesterday",
            locale = java.util.Locale.ENGLISH,
        )
        val messages = listOf(
            SharedMessage("m_wk", peerDest, false, peerDest, false, "Three days ago", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = threeDaysAgoTs),
            SharedMessage("m_yest", peerDest, false, peerDest, false, "From yesterday", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = now - dayMs),
            SharedMessage("m_today", peerDest, false, peerDest, true, "From today", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = now - 5_000L),
        )
        val bannerState = SharedConversationCallBannerState(
            callSnapshot = LxstCallEngine.CallSnapshot(
                state = LxstCallEngine.CallState.ACTIVE,
                startedAtMs = now - 65_000L,
            ),
            isVideo = true,
            onReturnToCall = {},
            onHangup = {},
        )

        DesktopComposeUiTest(width = 960, height = 1600, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = peerDest,
                            title = "Charlie",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = null,
                            isSharingLiveLocation = false,
                            messages = messages,
                            senderNameResolver = { "Charlie" },
                            typingSummary = null,
                            playingMessageHash = null,
                            isRecordingVoice = false,
                            imageLoader = { null },
                            onStartCall = {},
                            onStartVideoCall = {},
                            callActionsEnabled = false,
                            activeCallBanner = bannerState,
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
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Today").assertExists()
            onNodeWithText("Yesterday").assertExists()
            onNodeWithText(expectedWeekday).assertExists()
            onNodeWithText("Video call in progress", substring = true).assertExists()
            onNodeWithContentDescription("New call").assertIsNotEnabled()
            onNodeWithContentDescription("Video call").assertIsNotEnabled()
        }
    }

    @Test
    fun rendersGroupedChangelogSectionsInFrenchAndEnglish() {
        val groupedRelease = SharedChangelog.releases.first { it.version == "0.5.0" }
        DesktopComposeUiTest(width = 960, height = 2800, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "fr") {
                    SharedChangelogScreen(onBack = {})
                }
            }
            waitForIdle()
            onNodeWithText("v${SharedChangelog.latestVersion}").assertExists()
        }
        DesktopComposeUiTest(width = 960, height = 2800, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    SharedChangelogScreen(onBack = {})
                }
            }
            waitForIdle()
            onNodeWithText("v${SharedChangelog.latestVersion}").assertExists()
        }
        DesktopComposeUiTest(width = 960, height = 2800, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "fr") {
                    SharedChangelogCard(entry = groupedRelease, isLatest = false, languageTag = "fr")
                }
            }
            waitForIdle()
            onNodeWithText("v0.5.0").assertExists()
            onNodeWithText("Appels & Visio").assertExists()
            onNodeWithText("Conversations").assertExists()
            onNodeWithText("Contacts").assertExists()
            onNodeWithText("Divers").assertExists()
        }
        DesktopComposeUiTest(width = 960, height = 2800, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    SharedChangelogCard(entry = groupedRelease, isLatest = false, languageTag = "en")
                }
            }
            waitForIdle()
            onNodeWithText("v0.5.0").assertExists()
            onNodeWithText("Calls & Video").assertExists()
            onNodeWithText("Conversations").assertExists()
            onNodeWithText("Contacts").assertExists()
            onNodeWithText("Misc").assertExists()
        }
    }
}
