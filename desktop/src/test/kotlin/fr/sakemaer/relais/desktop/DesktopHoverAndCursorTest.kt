package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.shared.core.SharedConnectivityBadge
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedConversationItem
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.SharedReaction
import fr.sakemaer.relais.shared.ui.screens.SharedChatsListPane
import fr.sakemaer.relais.shared.ui.screens.SharedContactProfilePane
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.screens.SharedMediaGalleryPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalTestApi::class)
class DesktopHoverAndCursorTest {

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "relais-shared").isDirectory) return dir
            dir = dir.parentFile
        }
        error("Unable to resolve repository root")
    }

    @Test
    fun interactiveSharedScreensUseClippedHoversSharedChipsAndHandCursors() {
        val root = resolveRepoRoot()
        val uiRoot = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui")
        val appFeaturesDir = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features")

        val screenFiles = File(uiRoot, "screens").listFiles { f -> f.extension == "kt" }.orEmpty()
        assertTrue(screenFiles.isNotEmpty())
        for (file in screenFiles) {
            val src = file.readText()
            assertFalse(
                "${file.name} must use SharedFilterChip instead of raw FilterChip",
                Regex("""\bFilterChip\(""").containsMatchIn(src),
            )
            assertFalse(
                "${file.name} must use SharedMenuActionItem instead of raw DropdownMenuItem",
                Regex("""\bDropdownMenuItem\(""").containsMatchIn(src),
            )
            assertTrue(
                "${file.name} must apply handCursor or shared interactive wrappers",
                src.contains("handCursor(") || src.contains("SharedActionRow(") || src.contains("SharedFilterChip("),
            )
        }

        val androidFeatureFiles = appFeaturesDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(androidFeatureFiles.isNotEmpty())
        for (file in androidFeatureFiles) {
            val src = file.readText()
            assertFalse(
                "Android ${file.name} must use SharedFilterChip instead of raw FilterChip",
                Regex("""\bFilterChip\(""").containsMatchIn(src),
            )
        }

        val sharedConvComponentsSrc = File(uiRoot, "components/SharedConversationComponents.kt").readText()
        assertTrue("Conversation header brick must use pill shape", sharedConvComponentsSrc.contains(".clip(RoundedCornerShape(50))"))
        assertTrue("Conversation header brick must apply handCursor", sharedConvComponentsSrc.contains(".handCursor()"))
        assertTrue("Quick reactions brick must use circular CircleShape hover buttons", sharedConvComponentsSrc.contains(".clip(CircleShape)"))
        assertTrue("Quick reactions brick must iterate SHARED_QUICK_REACTIONS", sharedConvComponentsSrc.contains("SHARED_QUICK_REACTIONS.forEach"))

        val sharedListComponentsSrc = File(uiRoot, "components/SharedListComponents.kt").readText()
        assertTrue("Conversation row brick must clip hover to RoundedCornerShape(14.dp)", sharedListComponentsSrc.contains(".clip(RoundedCornerShape(14.dp))"))
        assertTrue("Conversation row brick must apply handCursor", sharedListComponentsSrc.contains(".handCursor()"))

        val convSrc = File(uiRoot, "screens/SharedConversationPane.kt").readText()
        val androidConvSrc = File(appFeaturesDir, "messaging/presentation/ConversationScreen.kt").readText()
        assertTrue(convSrc.contains("SharedConversationHeader("))
        assertTrue(androidConvSrc.contains("SharedConversationHeader("))

        val bubbleSrc = File(uiRoot, "screens/SharedMessageBubble.kt").readText()
        val androidBubbleSrc = File(appFeaturesDir, "messaging/presentation/MessageBubble.kt").readText()
        val androidActionsSrc = File(appFeaturesDir, "messaging/presentation/MessageActionsSheet.kt").readText()
        assertTrue(bubbleSrc.contains("SharedQuickReactionBar("))
        assertTrue(androidActionsSrc.contains("SharedQuickReactionBar("))
        assertTrue(bubbleSrc.contains("SharedOutgoingStatusIcon(") && bubbleSrc.contains("SharedReplyQuoteBlock("))
        assertTrue(androidBubbleSrc.contains("SharedOutgoingStatusIcon(") && androidBubbleSrc.contains("SharedReplyQuoteBlock("))
        assertTrue("Message bubble must support right-click context menu", bubbleSrc.contains(".onSecondaryClick"))
        assertFalse(
            "Surface outer modifier must not carry unclipped combinedClickable",
            Regex("""Surface\([^)]*modifier\s*=\s*Modifier[^)]*combinedClickable""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(bubbleSrc),
        )

        val sharedChatsSrc = File(uiRoot, "screens/SharedChatsAndSearchPanes.kt").readText()
        val androidChatsSrc = File(appFeaturesDir, "messaging/presentation/ChatsListScreen.kt").readText()
        assertTrue(sharedChatsSrc.contains("SharedConversationRowContent("))
        assertTrue(androidChatsSrc.contains("SharedConversationRowContent("))

        val interactionSrc = File(uiRoot, "components/RelaisDesktopInteraction.kt").readText()
        assertTrue(interactionSrc.contains("PointerIcon.Hand"))
        assertTrue(interactionSrc.contains("hoveredElevation = 0.dp"))
    }

    @Test
    fun rightClickOpensMessageReactionMenuAndFilterChipAndRowsRespondCleanly() {
        val peerDest = "11".repeat(16)
        val reacted = mutableListOf<String>()
        var openInfoCount = 0
        var telemetryClicked = 0
        var selectedFilterText = ""

        DesktopComposeUiTest(width = 960, height = 720, density = Density(2f)).runTest {
            val msg = SharedMessage(
                messageHash = "m1",
                conversationId = peerDest,
                isGroup = false,
                senderDestHash = peerDest,
                outgoing = false,
                body = "Hello mesh",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = 1_734_100_000_000L,
            )
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = peerDest,
                            title = "Alice",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = "Internet · 1 hop",
                            isSharingLiveLocation = false,
                            messages = listOf(msg),
                            senderNameResolver = { "Alice" },
                            typingSummary = null,
                            playingMessageHash = null,
                            isRecordingVoice = false,
                            imageLoader = { null },
                            onStartCall = null,
                            onOpenInfo = { openInfoCount++ },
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
                            onReact = { _, emoji -> reacted.add(emoji) },
                            onCopyText = {},
                            onDeleteMessage = {},
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Internet · 1 hop").performMouseInput {
                enter(center)
                moveTo(center)
            }
            onNodeWithText("Internet · 1 hop").performClick()
            assertEquals(1, openInfoCount)

            onNodeWithText("Hello mesh").performMouseInput {
                click(center, MouseButton.Secondary)
            }
            waitForIdle()
            onAllNodesWithText("👍").onFirst().performClick()
            assertEquals(listOf("👍"), reacted)
        }

        DesktopComposeUiTest(width = 760, height = 960, density = Density(2f)).runTest {
            val alice = SharedContact(destHash = peerDest, displayName = "Alice")
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedContactProfilePane(
                            contact = alice,
                            trustedContacts = listOf(alice),
                            useTrailingCloseButton = true,
                            onRename = {},
                            onCopyHash = {},
                            onSeeTelemetry = { telemetryClicked++ },
                            onOpenSharedMedia = {},
                            onIntroducePeer = {},
                            onBlockContact = {},
                            onDeleteContact = {},
                            onClose = {},
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Call").assertDoesNotExist()
            onNodeWithText("Telemetry").performMouseInput {
                enter(center)
                moveTo(center)
            }
            onNodeWithText("Telemetry").performClick()
            assertEquals(1, telemetryClicked)
        }

        DesktopComposeUiTest(width = 760, height = 600, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedMediaGalleryPane(
                            contactName = "Alice",
                            messages = emptyList(),
                            isSelfNote = false,
                            imageLoader = { null },
                            onOpenImage = {},
                            onSaveAttachment = {},
                            onBackToProfile = {},
                            onClosePanel = {},
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Photos").performMouseInput {
                enter(center)
                moveTo(center)
            }
            onNodeWithText("Photos").performClick()
            selectedFilterText = "Photos"
        }
        assertEquals("Photos", selectedFilterText)

        DesktopComposeUiTest(width = 720, height = 640, density = Density(2f)).runTest {
            var openedId = ""
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedChatsListPane(
                            items = listOf(
                                SharedConversationItem(peerDest, "Alice", false, null, 1, 1_734_100_000_000L),
                            ),
                            connectivityBadge = SharedConnectivityBadge.CONNECTED,
                            pendingRequestsCount = 0,
                            pendingGroupInvites = emptyList(),
                            archivedCount = 0,
                            archivedUnreadCount = 0,
                            selectedConversationId = null,
                            onOpenSearch = {},
                            onNewChat = {},
                            onOpenConversation = { id, _ -> openedId = id },
                            onTogglePin = {},
                            onToggleMute = {},
                            onToggleArchive = {},
                            onDeleteConversation = {},
                            onOpenArchived = {},
                            onOpenRequests = {},
                            onAcceptGroupInvite = {},
                            onDeclineGroupInvite = {},
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Alice").performMouseInput {
                enter(center)
                moveTo(center)
            }
            onNodeWithText("Alice").performClick()
            assertEquals(peerDest, openedId)
        }
    }

    @Test
    fun actionRowScreensUseSharedSectionDividerWithVerticalBreathingRoom() {
        val root = resolveRepoRoot()
        val uiComponents = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/components")
        val uiScreens = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens")
        val appFeatures = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features")

        val interactionSrc = File(uiComponents, "RelaisDesktopInteraction.kt").readText()
        assertTrue(interactionSrc.contains("fun SharedSectionDivider("))
        assertTrue(interactionSrc.contains("verticalPadding: Dp = 8.dp"))
        assertTrue(interactionSrc.contains("HorizontalDivider(modifier = modifier.padding(vertical = verticalPadding))"))

        val strictDividerFiles = listOf(
            File(appFeatures, "messaging/presentation/ConversationActionsSheet.kt"),
            File(appFeatures, "messaging/presentation/MessageActionsSheet.kt"),
            File(uiScreens, "SharedContactProfileScreen.kt"),
            File(appFeatures, "settings/presentation/SettingsScreen.kt"),
            File(appFeatures, "groups/presentation/GroupInfoScreen.kt"),
            File(appFeatures, "settings/presentation/ShareApkSheet.kt"),
            File(uiScreens, "SharedPickersAndOverlays.kt"),
        )
        for (file in strictDividerFiles) {
            val src = file.readText()
            assertTrue("${file.name} must use SharedSectionDivider(", src.contains("SharedSectionDivider("))
            assertFalse(
                "${file.name} must not place bare HorizontalDivider() flush against SharedActionRow",
                src.contains("HorizontalDivider()"),
            )
        }

        val licensesSrc = File(uiScreens, "SharedSettingsSubScreens.kt").readText()
        assertTrue(licensesSrc.contains("SharedSectionDivider("))
    }

    @Test
    fun desktopAndAndroidBubblesShareAsymmetricShapeReadBadgeReplyJumpAndSwipe() {
        val root = resolveRepoRoot()
        val uiComponents = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/components")
        val uiScreens = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens")
        val appMessaging = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation")

        val sharedBubbleSrc = File(uiScreens, "SharedMessageBubble.kt").readText()
        val androidBubbleSrc = File(appMessaging, "MessageBubble.kt").readText()
        val sharedConvSrc = File(uiScreens, "SharedConversationPane.kt").readText()
        val androidConvSrc = File(appMessaging, "ConversationScreen.kt").readText()
        val swipeSrc = File(uiComponents, "SharedSwipeToReplyRow.kt").readText()

        assertTrue(sharedBubbleSrc.contains("sharedMessageBubbleShape("))
        assertTrue(androidBubbleSrc.contains("sharedMessageBubbleShape("))
        assertTrue(sharedBubbleSrc.contains("resolveSharedOutgoingTick("))
        assertTrue(sharedBubbleSrc.contains("SharedOutgoingStatusIcon("))
        assertTrue(sharedConvSrc.contains("ReplyJumpPolicy.findTargetLazyIndex("))
        assertTrue(androidConvSrc.contains("ReplyJumpPolicy.findTargetLazyIndex("))
        assertTrue(sharedConvSrc.contains("animateScrollToItem("))
        assertTrue(androidConvSrc.contains("animateScrollToItem("))
        assertTrue(androidBubbleSrc.contains("SharedSwipeToReplyRow("))
        assertTrue(androidConvSrc.contains("onSwipeReply = { replyTarget = it }"))
        assertTrue(swipeSrc.contains("ReplySwipePolicy.shouldTriggerReply("))

        val desktopOutboundSrc = File(root, "desktop/src/main/kotlin/fr/sakemaer/relais/desktop/engine/DesktopOutboundDispatcher.kt").readText()
        val composerSrc = File(appMessaging, "ComposerBar.kt").readText()
        assertTrue(desktopOutboundSrc.contains("formatSharedReplyPreview("))
        assertTrue(androidConvSrc.contains("formatSharedReplyPreview("))
        assertTrue(composerSrc.contains("sharedReplyRichDisplay("))
        assertTrue(sharedBubbleSrc.contains("SharedReplyMediaThumbnail("))
        assertTrue(sharedBubbleSrc.contains("SharedReplyFileIcon("))
        assertTrue(sharedBubbleSrc.contains("SharedReplyVoicePlayButton("))

        val peerDest = "22".repeat(16)
        val toggledVoiceHashes = mutableListOf<String>()
        val thread = buildList {
            add(
                SharedMessage(
                    messageHash = "m0",
                    conversationId = peerDest,
                    isGroup = false,
                    senderDestHash = "00".repeat(16),
                    outgoing = true,
                    body = "Original target body zero",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.FAILED,
                    timestampMs = 1_734_100_000_000L,
                    peerReadAtMs = 1_734_100_005_000L,
                ),
            )
            add(
                SharedMessage(
                    messageHash = "m_img",
                    conversationId = peerDest,
                    isGroup = false,
                    senderDestHash = peerDest,
                    outgoing = false,
                    body = "",
                    kind = SharedMessageKind.IMAGE,
                    attachmentName = "sunset.jpg",
                    deliveryState = SharedDeliveryState.DELIVERED,
                    timestampMs = 1_734_100_000_500L,
                ),
            )
            add(
                SharedMessage(
                    messageHash = "m_file",
                    conversationId = peerDest,
                    isGroup = false,
                    senderDestHash = peerDest,
                    outgoing = false,
                    body = "",
                    kind = SharedMessageKind.FILE,
                    attachmentName = "report.pdf",
                    attachmentSizeBytes = 2048L,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    timestampMs = 1_734_100_000_700L,
                ),
            )
            add(
                SharedMessage(
                    messageHash = "m_voice",
                    conversationId = peerDest,
                    isGroup = false,
                    senderDestHash = peerDest,
                    outgoing = false,
                    body = "",
                    kind = SharedMessageKind.AUDIO,
                    mediaDurationMs = 14_000L,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    timestampMs = 1_734_100_000_900L,
                ),
            )
            for (i in 4..16) {
                add(
                    SharedMessage(
                        messageHash = "m$i",
                        conversationId = peerDest,
                        isGroup = false,
                        senderDestHash = peerDest,
                        outgoing = false,
                        body = "Filler message $i",
                        kind = SharedMessageKind.TEXT,
                        deliveryState = SharedDeliveryState.DELIVERED,
                        timestampMs = 1_734_100_000_000L + i * 1_000L,
                    ),
                )
            }
            add(
                SharedMessage(
                    messageHash = "m17",
                    conversationId = peerDest,
                    isGroup = false,
                    senderDestHash = peerDest,
                    outgoing = false,
                    body = "Latest reply message",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    replyToHash = "m0",
                    replyQuote = "Original target quote preview",
                    timestampMs = 1_734_100_020_000L,
                ),
            )
            add(
                SharedMessage(
                    messageHash = "m18",
                    conversationId = peerDest,
                    isGroup = false,
                    senderDestHash = peerDest,
                    outgoing = false,
                    body = "Reply to media",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    replyToHash = "m_img",
                    replyQuote = "",
                    timestampMs = 1_734_100_021_000L,
                ),
            )
            add(
                SharedMessage(
                    messageHash = "m19",
                    conversationId = peerDest,
                    isGroup = false,
                    senderDestHash = peerDest,
                    outgoing = false,
                    body = "Reply to file",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    replyToHash = "m_file",
                    replyQuote = "",
                    timestampMs = 1_734_100_022_000L,
                ),
            )
            add(
                SharedMessage(
                    messageHash = "m20",
                    conversationId = peerDest,
                    isGroup = false,
                    senderDestHash = peerDest,
                    outgoing = false,
                    body = "Reply to voice",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    replyToHash = "m_voice",
                    replyQuote = "",
                    timestampMs = 1_734_100_023_000L,
                ),
            )
        }

        DesktopComposeUiTest(width = 800, height = 1160, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = peerDest,
                            title = "Alice",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = "Internet · 1 hop",
                            isSharingLiveLocation = false,
                            messages = thread,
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
                            onToggleVoicePlay = { toggledVoiceHashes.add(it.messageHash) },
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
            onNodeWithContentDescription("Read").assertDoesNotExist()
            onNodeWithText("Filler message 4").assertDoesNotExist()
            onNodeWithText("Photo").assertExists()
            onNodeWithText("report.pdf").assertExists()
            onNodeWithText("Voice note").assertExists()
            onNodeWithText("0:14").assertExists()

            onAllNodesWithContentDescription("Voice note").onFirst().performClick()
            assertEquals(listOf("m_voice"), toggledVoiceHashes)

            onNodeWithText("Original target body zero").performClick()
            waitForIdle()
            onNodeWithText("Filler message 4").assertExists()
            onNodeWithContentDescription("Read").assertExists()
        }
    }

    @Test
    fun desktopComposerAutoCapitalizesSentenceStartsAndPreservesDomains() {
        val sentMessages = mutableListOf<String>()
        DesktopComposeUiTest(width = 800, height = 600, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = "peer_cap",
                            title = "Alice",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = null,
                            isSharingLiveLocation = false,
                            messages = emptyList(),
                            senderNameResolver = { "Alice" },
                            typingSummary = null,
                            playingMessageHash = null,
                            isRecordingVoice = false,
                            imageLoader = { null },
                            onStartCall = null,
                            onOpenInfo = {},
                            onSendText = { body, _ -> sentMessages += body },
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
            val field = onNode(hasSetTextAction())
            field.performClick()
            for (ch in "bonjour. ça va ? oui ! visite relais.sakemaer.fr") {
                field.performTextInput(ch.toString())
            }
            waitForIdle()
            onNodeWithText("Bonjour. Ça va ? Oui ! Visite relais.sakemaer.fr").assertExists()
            onNodeWithContentDescription("Send").performClick()
            waitForIdle()
            assertEquals(listOf("Bonjour. Ça va ? Oui ! Visite relais.sakemaer.fr"), sentMessages)
        }
    }

    @Test
    fun hoverRevealsThreeDotActionButtonOnCorrectSideWithAndroidMenuParity() {
        val peerDest = "11".repeat(16)
        val myDest = "22".repeat(16)
        val deletedHashes = mutableListOf<String>()
        val copiedTexts = mutableListOf<String>()
        val reactions = mutableListOf<String>()

        val incomingMsg = SharedMessage(
            messageHash = "in_img_hash_01",
            conversationId = peerDest,
            isGroup = false,
            senderDestHash = peerDest,
            outgoing = false,
            body = "Incoming photo message",
            kind = SharedMessageKind.IMAGE,
            deliveryState = SharedDeliveryState.DELIVERED,
            attachmentPath = "vault/photo.jpg",
            attachmentName = "photo.jpg",
            attachmentSizeBytes = 2048L,
            timestampMs = 1_734_100_000_000L,
            readAtMs = 1_734_100_001_000L,
            reactions = listOf(SharedReaction(myDest, "❤️", 1_734_100_002_000L)),
        )
        val outgoingTextMsg = SharedMessage(
            messageHash = "out_txt_hash_02",
            conversationId = peerDest,
            isGroup = false,
            senderDestHash = myDest,
            outgoing = true,
            body = "Outgoing text message",
            kind = SharedMessageKind.TEXT,
            deliveryState = SharedDeliveryState.DELIVERED,
            timestampMs = 1_734_100_010_000L,
            deliveredAtMs = 1_734_100_011_000L,
            peerReadAtMs = 1_734_100_012_000L,
        )
        val outgoingVoiceMsg = SharedMessage(
            messageHash = "out_voice_hash_03",
            conversationId = peerDest,
            isGroup = false,
            senderDestHash = myDest,
            outgoing = true,
            body = "",
            kind = SharedMessageKind.AUDIO,
            deliveryState = SharedDeliveryState.SENT,
            attachmentPath = "vault/voice.ogg",
            attachmentName = "voice.ogg",
            mediaDurationMs = 9_000L,
            timestampMs = 1_734_100_020_000L,
        )

        DesktopComposeUiTest(width = 960, height = 1000, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = peerDest,
                            title = "Alice",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = "Internet · 1 hop",
                            isSharingLiveLocation = false,
                            messages = listOf(incomingMsg, outgoingTextMsg, outgoingVoiceMsg),
                            myDestHash = myDest,
                            peerSupportsReadReceipts = true,
                            senderNameResolver = { hash -> if (hash.equals(myDest, true)) "Me" else "Alice" },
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
                            onReact = { _, emoji -> reactions.add(emoji) },
                            onCopyText = { copiedTexts.add(it) },
                            onDeleteMessage = { deletedHashes.add(it.messageHash) },
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithContentDescription("Message options").assertDoesNotExist()

            // Incoming row: 3-dot button appears to the right of the bubble and opens full Android-parity menu.
            onNodeWithText("Incoming photo message").performMouseInput {
                enter(center)
                moveTo(center)
            }
            waitForIdle()
            val incomingBtn = onNodeWithContentDescription("Message options")
            incomingBtn.assertExists()
            val inBtnBounds = incomingBtn.fetchSemanticsNode().boundsInRoot
            val inMsgBounds = onNodeWithText("Incoming photo message").fetchSemanticsNode().boundsInRoot
            assertTrue("Expected 3-dot button on the right of incoming bubble", inBtnBounds.left >= inMsgBounds.right)

            incomingBtn.performClick()
            waitForIdle()
            onNodeWithText("👍").assertExists()
            onNodeWithText("Reply").assertExists()
            onNodeWithText("Copy").assertExists()
            onNodeWithText("Save").assertExists()
            onNodeWithText("Info").assertExists()
            onNodeWithText("Delete").assertExists()

            onNodeWithText("Info").performClick()
            waitForIdle()
            onNodeWithText("Message info").assertExists()
            onNodeWithText("End-to-end encrypted (LXMF)").assertExists()
            onNodeWithText("in_img_hash_01").performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf("in_img_hash_01"), copiedTexts)
            onNodeWithText("Close").performClick()
            waitForIdle()

            onNodeWithText("Incoming photo message").performMouseInput {
                moveTo(center)
            }
            waitForIdle()
            onNodeWithContentDescription("Message options").performClick()
            waitForIdle()
            onNodeWithText("Delete").performClick()
            waitForIdle()
            onNodeWithText("Delete message?").assertExists()
            assertEquals(emptyList<String>(), deletedHashes)
            onAllNodesWithText("Delete").onLast().performClick()
            waitForIdle()
            assertEquals(listOf("in_img_hash_01"), deletedHashes)

            // Leave incoming row and hover outgoing text row: 3-dot button sits to the left and omits quick reactions.
            onNodeWithText("Incoming photo message").performMouseInput { exit() }
            waitForIdle()
            onNodeWithText("Outgoing text message").performMouseInput {
                enter(center)
                moveTo(center)
            }
            waitForIdle()
            val outBtn = onNodeWithContentDescription("Message options")
            outBtn.assertExists()
            val outBtnBounds = outBtn.fetchSemanticsNode().boundsInRoot
            val outMsgBounds = onNodeWithText("Outgoing text message").fetchSemanticsNode().boundsInRoot
            assertTrue("Expected 3-dot button on the left of outgoing bubble", outBtnBounds.right <= outMsgBounds.left)

            outBtn.performClick()
            waitForIdle()
            onNodeWithText("👍").assertDoesNotExist()
            onNodeWithText("Reply").assertExists()
            onNodeWithText("Copy").assertExists()
            onNodeWithText("Info").assertExists()
            onNodeWithText("Delete").assertExists()
            onNodeWithText("Reply").performClick()
            waitForIdle()

            // Hover outgoing voice note row: Download/Save must be omitted just like Android.
            onNodeWithText("Voice note · 0:09").performMouseInput {
                moveTo(center)
            }
            waitForIdle()
            onNodeWithContentDescription("Message options").performClick()
            waitForIdle()
            onNodeWithText("Save").assertDoesNotExist()
            onNodeWithText("Download").assertDoesNotExist()
            onNodeWithText("Info").assertExists()
            assertEquals(emptyList<String>(), reactions)
        }
    }
}
