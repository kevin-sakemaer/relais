package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopMediaSendHelper
import fr.sakemaer.relais.desktop.engine.DesktopOutboundDispatcher
import fr.sakemaer.relais.desktop.engine.DesktopStreamingOutboundHelper
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentDisplay
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentKind
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.components.SharedPendingAttachment
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalTestApi::class)
class DesktopPendingAttachmentCaptionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun stagedImageShowsPreviewTopRightRemoveAndCaptionSendWithOptionCDialog() {
        val convId = "11".repeat(16)
        val previewBmp = ImageBitmap(16, 16)
        val sentCalls = mutableListOf<Pair<String, SharedMessage?>>()
        var removeCount = 0

        DesktopComposeUiTest(width = 820, height = 760, density = Density(2f)).runTest {
            var draft by mutableStateOf("")
            var replyTarget by mutableStateOf<SharedMessage?>(
                SharedMessage(
                    messageHash = "orig_hash_1",
                    conversationId = convId,
                    isGroup = false,
                    senderDestHash = convId,
                    outgoing = false,
                    body = "Original question",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    timestampMs = 1_000L,
                ),
            )
            var pending by mutableStateOf<SharedPendingAttachment?>(
                SharedPendingAttachment(
                    display = PendingAttachmentDisplay(
                        kind = PendingAttachmentKind.IMAGE,
                        fileName = "sunset.jpg",
                        sizeBytes = 12_288L,
                    ),
                    previewBitmap = previewBmp,
                ),
            )

            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = convId,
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
                            onSendText = { body, rep -> sentCalls += body to rep },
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
                            draft = draft,
                            onDraftChange = { draft = it },
                            replyTarget = replyTarget,
                            onReplyTargetChange = { replyTarget = it },
                            pendingAttachment = pending,
                            onRemovePendingAttachment = {
                                removeCount++
                                pending = null
                            },
                        )
                    }
                }
            }
            waitForIdle()

            onNodeWithTag("pending_attachment_banner").assertIsDisplayed()
            onNodeWithText("sunset.jpg").assertDoesNotExist()
            onNodeWithText("12 KB").assertDoesNotExist()
            onNodeWithContentDescription("sunset.jpg").assertIsDisplayed()
            onNodeWithText("Add a caption…").assertIsDisplayed()
            onNodeWithTag("composer_send_btn").assertIsDisplayed()
            onNodeWithTag("pending_attachment_remove").assertIsDisplayed()
            onNodeWithContentDescription("Remove attachment").assertIsDisplayed()

            // Option C: clicking thumbnail opens full-screen preview dialog and close dismisses it
            onNodeWithTag("pending_attachment_preview").performClick()
            waitForIdle()
            onNodeWithTag("pending_image_preview_dialog").assertIsDisplayed()
            onNodeWithText("sunset.jpg").assertDoesNotExist()
            onNodeWithText("12 KB").assertDoesNotExist()
            onNode(hasContentDescription("sunset.jpg") and hasAnyAncestor(hasTestTag("pending_image_preview_dialog"))).assertIsDisplayed()
            onNodeWithTag("pending_image_preview_close").assertIsDisplayed()
            onNodeWithTag("pending_image_preview_close").performClick()
            waitForIdle()
            onNodeWithTag("pending_image_preview_dialog").assertDoesNotExist()

            // Removing staged attachment keeps any typed draft text intact
            onNodeWithTag("composer_input").performTextInput("Draft survives")
            waitForIdle()
            onNodeWithTag("pending_attachment_remove").performClick()
            waitForIdle()
            assertEquals(1, removeCount)
            onNodeWithTag("pending_attachment_banner").assertDoesNotExist()
            assertEquals("Draft survives", draft)
            onNodeWithText("Draft survives").assertIsDisplayed()
            draft = ""
            waitForIdle()
            onNodeWithText("Message…").assertIsDisplayed()

            // Re-stage attachment, add caption with replyTarget, and send
            pending = SharedPendingAttachment(
                display = PendingAttachmentDisplay(PendingAttachmentKind.IMAGE, "sunset.jpg", 12_288L),
                previewBitmap = previewBmp,
            )
            waitForIdle()
            onNodeWithTag("composer_input").performTextInput("Sunset over Alps")
            waitForIdle()
            onNodeWithTag("composer_send_btn").performClick()
            waitForIdle()

            assertEquals(1, sentCalls.size)
            assertEquals("Sunset over Alps", sentCalls[0].first)
            assertEquals("orig_hash_1", sentCalls[0].second?.messageHash)
            assertEquals("", draft)

            // Sending staged attachment with empty caption is allowed
            onNodeWithTag("composer_send_btn").performClick()
            waitForIdle()
            assertEquals(2, sentCalls.size)
            assertEquals("", sentCalls[1].first)
        }
    }

    @Test
    fun stagedFileShowsNameSizeAndRemoveCross() {
        val convId = "22".repeat(16)
        var removed = 0
        DesktopComposeUiTest(width = 820, height = 760, density = Density(2f)).runTest {
            var pending by mutableStateOf<SharedPendingAttachment?>(
                SharedPendingAttachment(
                    display = PendingAttachmentDisplay(PendingAttachmentKind.FILE, "notes.pdf", 2048L),
                ),
            )
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = convId,
                            title = "Bob",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = null,
                            isSharingLiveLocation = false,
                            messages = emptyList(),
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
                            pendingAttachment = pending,
                            onRemovePendingAttachment = {
                                removed++
                                pending = null
                            },
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("notes.pdf").assertIsDisplayed()
            onNodeWithText("2 KB").assertIsDisplayed()
            onNodeWithTag("pending_attachment_remove").performClick()
            waitForIdle()
            assertEquals(1, removed)
            onNodeWithTag("pending_attachment_banner").assertDoesNotExist()
        }
    }

    @Test
    fun stagedVideoOmitsNameAndSizeWhileKeepingDurationBadgeAndRemoveCross() {
        val convId = "33".repeat(16)
        var removed = 0
        DesktopComposeUiTest(width = 820, height = 760, density = Density(2f)).runTest {
            var pending by mutableStateOf<SharedPendingAttachment?>(
                SharedPendingAttachment(
                    display = PendingAttachmentDisplay(
                        kind = PendingAttachmentKind.VIDEO,
                        fileName = "clip.mp4",
                        sizeBytes = 4096L,
                        durationMs = 65_000L,
                    ),
                    previewBitmap = ImageBitmap(16, 16),
                ),
            )
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = convId,
                            title = "Carol",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = null,
                            isSharingLiveLocation = false,
                            messages = emptyList(),
                            senderNameResolver = { "Carol" },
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
                            pendingAttachment = pending,
                            onRemovePendingAttachment = {
                                removed++
                                pending = null
                            },
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithTag("pending_attachment_banner").assertIsDisplayed()
            onNodeWithText("clip.mp4").assertDoesNotExist()
            onNodeWithText("4 KB").assertDoesNotExist()
            onNodeWithContentDescription("clip.mp4").assertIsDisplayed()
            onNodeWithText("1:05").assertIsDisplayed()
            onNodeWithTag("pending_attachment_preview").assertDoesNotExist()
            onNodeWithTag("pending_attachment_remove").assertIsDisplayed()
            onNodeWithTag("pending_attachment_remove").performClick()
            waitForIdle()
            assertEquals(1, removed)
            onNodeWithTag("pending_attachment_banner").assertDoesNotExist()
        }
    }

    @Test
    fun desktopOutboundPersistsCaptionReplyAndLxmfAttachmentFields() {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempFolder.root.path, osName = "Linux")
        val vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
        val db = DesktopDatabase(dirs)
        val transport = RnsTransport()
        val router = LxmfRouter(transport, RnsIdentity.generate(), "Me")
        try {
            val idDao = DesktopIdentityNetworkDao(db, vault)
            val contactsDao = DesktopContactsGroupsDao(db, vault)
            val msgsDao = DesktopMessagesDao(db, vault, contactsDao)
            idDao.resolveOrCreateIdentity("Me", true)
            val outbound = DesktopOutboundDispatcher(idDao, contactsDao, msgsDao, vault)
            val replyParent = SharedMessage(
                messageHash = "a".repeat(64),
                conversationId = SharedConstants.SELF_NOTE_ID,
                isGroup = false,
                senderDestHash = "b".repeat(32),
                outgoing = false,
                body = "Parent message",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = 1_000L,
            )
            val imgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
            runBlocking {
                outbound.sendPreparedAttachment(
                    router = router,
                    transport = transport,
                    convId = SharedConstants.SELF_NOTE_ID,
                    isGroup = false,
                    att = DesktopMediaSendHelper.PreparedDesktopAttachment(
                        kind = SharedMessageKind.IMAGE,
                        bytes = imgBytes,
                        fileName = "cap.jpg",
                        mimeType = "image/jpeg",
                        width = 100,
                        height = 80,
                    ),
                    caption = "  Caption with reply  ",
                    replyTo = replyParent,
                )
            }
            val saved = msgsDao.listMessages(SharedConstants.SELF_NOTE_ID).single()
            assertEquals(SharedMessageKind.IMAGE, saved.kind)
            assertEquals("Caption with reply", saved.body)
            assertEquals(replyParent.messageHash, saved.replyToHash)
            val prepared = DesktopStreamingOutboundHelper.buildPreparedWire(contactsDao, vault, saved, router.deliveryDestHex)
            assertTrue(prepared.fields.containsKey(LxmfConstants.FIELD_IMAGE))
            assertTrue(prepared.fields.containsKey(LxmfConstants.FIELD_REPLY_TO))
        } finally {
            transport.shutdown()
            db.close()
        }
    }
}
