package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.features.messaging.domain.MessageStatusDisplayPolicy
import fr.sakemaer.relais.features.messaging.domain.OutgoingStatusIndicator
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageConversationType
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.presentation.buildPartitionedConversations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SelfNoteConversationTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "app/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun isSelfNoteMatchesCanonicalIdCaseInsensitively() {
        assertEquals("relais_self_notes", SelfNoteConversation.CONVERSATION_ID)
        assertTrue(SelfNoteConversation.isSelfNote("relais_self_notes"))
        assertTrue(SelfNoteConversation.isSelfNote("  RELAIS_SELF_NOTES "))
        assertFalse(SelfNoteConversation.isSelfNote(null))
        assertFalse(SelfNoteConversation.isSelfNote(""))
        assertFalse(SelfNoteConversation.isSelfNote("   "))
        assertFalse(SelfNoteConversation.isSelfNote("6b39343a0123456789abcdef01234567"))
    }

    @Test
    fun buildPartitionedConversationsExcludesSelfNoteUntilUsedAndRespectsPrefs() {
        val (activeEmpty, archivedEmpty) = buildPartitionedConversations(
            trustedContacts = emptyList(),
            groups = emptyList(),
            summaries = emptyMap(),
            prefs = emptyMap(),
            selfNoteTitle = "Notes à moi-même",
        )
        assertTrue(activeEmpty.isEmpty())
        assertTrue(archivedEmpty.isEmpty())

        val selfMsg = MessageModel(
            messageHash = "self-1",
            conversationId = SelfNoteConversation.CONVERSATION_ID,
            conversationType = MessageConversationType.DIRECT,
            senderDestHash = "myhex",
            outgoing = true,
            body = "Mémo local",
            messageKind = MessageContentKind.TEXT,
            deliveryStatus = MessageDeliveryStatus.DELIVERED,
            attachmentPath = "",
            attachmentMime = "",
            attachmentName = "",
            attachmentSizeBytes = 0L,
            mediaDurationMs = 0L,
            metadataJson = "",
            replyToHash = "",
            replyQuote = "",
            timestampMs = 5_000L,
            readAtMs = 0L,
            deliveredAtMs = 0L,
            peerReadAtMs = 0L,
        )
        val (activePinned, archivedNone) = buildPartitionedConversations(
            trustedContacts = emptyList(),
            groups = emptyList(),
            summaries = mapOf(
                SelfNoteConversation.CONVERSATION_ID to ConversationPreview(
                    conversationId = SelfNoteConversation.CONVERSATION_ID,
                    conversationType = MessageConversationType.DIRECT,
                    lastMessage = selfMsg,
                    unreadCount = 3,
                ),
            ),
            prefs = mapOf(
                SelfNoteConversation.CONVERSATION_ID to ConversationSettings(
                    conversationId = SelfNoteConversation.CONVERSATION_ID,
                    archived = false,
                    pinned = true,
                    muted = false,
                    updatedAtMs = 0L,
                ),
            ),
            selfNoteTitle = "Notes à moi-même",
        )
        assertEquals(1, activePinned.size)
        assertTrue(archivedNone.isEmpty())
        val item = activePinned[0]
        assertEquals(SelfNoteConversation.CONVERSATION_ID, item.id)
        assertEquals("Notes à moi-même", item.title)
        assertTrue(item.isSelfNote)
        assertFalse(item.isGroup)
        assertTrue(item.isPinned)
        assertEquals(0, item.unreadCount)

        val (activeArch, archivedYes) = buildPartitionedConversations(
            trustedContacts = emptyList(),
            groups = emptyList(),
            summaries = mapOf(
                SelfNoteConversation.CONVERSATION_ID to ConversationPreview(
                    conversationId = SelfNoteConversation.CONVERSATION_ID,
                    conversationType = MessageConversationType.DIRECT,
                    lastMessage = selfMsg,
                    unreadCount = 0,
                ),
            ),
            prefs = mapOf(
                SelfNoteConversation.CONVERSATION_ID to ConversationSettings(
                    conversationId = SelfNoteConversation.CONVERSATION_ID,
                    archived = true,
                    pinned = false,
                    muted = false,
                    updatedAtMs = 0L,
                ),
            ),
            selfNoteTitle = "Notes à moi-même",
        )
        assertTrue(activeArch.isEmpty())
        assertEquals(1, archivedYes.size)
    }

    @Test
    fun selfNoteWiringIsZeroNetworkAndDisabledInUnsupportedUiActions() {
        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")

        val gatewaySrc = File(mainSrc, "service/RelaisOutboundGateway.kt").readText()
        val dispatcherSrc = File(mainSrc, "service/RelaisOutboundDispatcher.kt").readText()
        val pickerSrc = File(mainSrc, "features/contacts/presentation/ContactsPickerSheet.kt").readText()
        val rootSrc = File(mainSrc, "ui/RelaisRootApp.kt").readText()
        val convHostSrc = File(mainSrc, "ui/RelaisConversationHost.kt").readText()
        val locSheetSrc = File(mainSrc, "features/location/presentation/LocationPickerSheet.kt").readText()

        assertTrue(
            "RelaisOutboundGateway must short-circuit SelfNoteConversation without sending over LXMF",
            gatewaySrc.contains("SelfNoteConversation.isSelfNote") &&
                gatewaySrc.contains("DeliveryState.DELIVERED"),
        )
        assertTrue(
            "RelaisOutboundDispatcher must guard sendSingleMessage against SelfNoteConversation",
            dispatcherSrc.contains("SelfNoteConversation.isSelfNote"),
        )
        val sharedPickersSrc = File(
            findRepoRoot(),
            "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/SharedPickersAndOverlays.kt",
        ).readText()
        assertTrue(
            "ContactsPickerSheet must delegate onSelectSelfNote to SharedContactsPickerPane with self_note_title",
            pickerSrc.contains("onSelectSelfNote") &&
                pickerSrc.contains("SharedContactsPickerPane(") &&
                sharedPickersSrc.contains("self_note_title"),
        )
        assertTrue(
            "RelaisRootApp must support SelfNoteConversation in share picker and conversation list",
            rootSrc.contains("SelfNoteConversation.CONVERSATION_ID") && rootSrc.contains("selfNoteTitle"),
        )
        assertTrue(
            "RelaisConversationHost must disable calls/live location for self-note",
            convHostSrc.contains("SelfNoteConversation.isSelfNote") &&
                convHostSrc.contains("allowLiveSharing = !isSelfNote") &&
                convHostSrc.contains("isSelfNote = isSelfNote"),
        )
        assertTrue(
            "LocationPickerSheet must guard live sharing section with allowLiveSharing",
            locSheetSrc.contains("allowLiveSharing") && locSheetSrc.contains("if (allowLiveSharing)"),
        )
    }

    @Test
    fun selfNoteMessagesStartAsReadAndSchemaBackfillsLegacyRows() {
        assertEquals(
            9_999L,
            SelfNoteConversation.initialPeerReadAtMs(SelfNoteConversation.CONVERSATION_ID, isGroup = false, nowMs = 9_999L),
        )
        assertEquals(
            0L,
            SelfNoteConversation.initialPeerReadAtMs(SelfNoteConversation.CONVERSATION_ID, isGroup = true, nowMs = 9_999L),
        )
        assertEquals(
            0L,
            SelfNoteConversation.initialPeerReadAtMs("6b39343a0123456789abcdef01234567", isGroup = false, nowMs = 9_999L),
        )
        assertEquals(
            0L,
            SelfNoteConversation.initialPeerReadAtMs(null, isGroup = false, nowMs = 9_999L),
        )
        assertEquals(
            OutgoingStatusIndicator.READ,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(
                deliveryStatus = MessageDeliveryStatus.DELIVERED,
                peerReadAtMs = SelfNoteConversation.initialPeerReadAtMs(SelfNoteConversation.CONVERSATION_ID, false, 9_999L),
            ),
        )

        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val gatewaySrc = File(mainSrc, "service/RelaisOutboundGateway.kt").readText()
        val schemaSrc = File(mainSrc, "data/db/RelaisDatabaseSchema.kt").readText()

        assertTrue(gatewaySrc.contains("SelfNoteConversation.initialPeerReadAtMs("))
        assertTrue(gatewaySrc.contains("peerReadAtMs ="))
        val dbVer = Regex("""const\s+val\s+DB_VERSION\s*=\s*(\d+)""").find(schemaSrc)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        assertTrue("Expected DB_VERSION >= 9, got $dbVer", dbVer >= 9)
        assertTrue(schemaSrc.contains("relais_self_notes"))
        assertTrue(schemaSrc.contains("peer_read_at_ms"))
    }
}
