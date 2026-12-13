package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageConversationType
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.presentation.ConversationListItemUi
import fr.sakemaer.relais.features.messaging.presentation.filterConversationSearchItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChatsSearchFilterTest {

    private fun sampleItem(
        id: String,
        title: String,
        body: String = "",
        attachmentName: String = "",
        isGroup: Boolean = false,
    ): ConversationListItemUi = ConversationListItemUi(
        id = id,
        title = title,
        isGroup = isGroup,
        lastMessage = if (body.isNotEmpty() || attachmentName.isNotEmpty()) {
            MessageModel(
                messageHash = "msg_$id",
                conversationId = id,
                conversationType = if (isGroup) MessageConversationType.GROUP else MessageConversationType.DIRECT,
                senderDestHash = id,
                outgoing = false,
                body = body,
                messageKind = if (attachmentName.isNotEmpty()) MessageContentKind.FILE else MessageContentKind.TEXT,
                deliveryStatus = MessageDeliveryStatus.DELIVERED,
                attachmentPath = "",
                attachmentMime = "",
                attachmentName = attachmentName,
                attachmentSizeBytes = 0L,
                mediaDurationMs = 0L,
                metadataJson = "",
                replyToHash = "",
                replyQuote = "",
                timestampMs = 1_000L,
                readAtMs = 0L,
                deliveredAtMs = 0L,
                peerReadAtMs = 0L,
            )
        } else null,
        unreadCount = 0,
        sortTimestampMs = 1_000L,
    )

    @Test
    fun blankQueryReturnsAllContactsAndConversationsUnfiltered() {
        val all = listOf(
            sampleItem("aa11", "Céline"),
            sampleItem("bb22", "Bob"),
            sampleItem("gg33", "Randonnée Alpes", isGroup = true),
        )
        assertEquals(all, filterConversationSearchItems(all, ""))
        assertEquals(all, filterConversationSearchItems(all, "   "))
    }

    @Test
    fun queryFiltersAccentInsensitivelyAcrossTitleBodyAttachmentAndId() {
        val celine = sampleItem("aa11", "Céline", body = "On se retrouve demain matin")
        val bob = sampleItem("bb22", "Bob", attachmentName = "itineraire_gps.gpx")
        val group = sampleItem("gg33", "Équipe Secours", isGroup = true)
        val all = listOf(celine, bob, group)

        assertEquals(listOf(celine), filterConversationSearchItems(all, "celine"))
        assertEquals(listOf(celine), filterConversationSearchItems(all, "demain"))
        assertEquals(listOf(bob), filterConversationSearchItems(all, "itineraire"))
        assertEquals(listOf(group), filterConversationSearchItems(all, "equipe"))
        assertEquals(listOf(bob), filterConversationSearchItems(all, "bb22"))
        assertTrue(filterConversationSearchItems(all, "introuvable").isEmpty())
    }

    @Test
    fun mainChatsListScreenDoesNotEmbedInlineSearchField() {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !File(dir, "settings.gradle.kts").isFile) dir = dir.parentFile
        val chatsList = File(
            dir!!,
            "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ChatsListScreen.kt",
        ).readText()
        assertFalse("ChatsListScreen must stay clean without inline OutlinedTextField search", chatsList.contains("OutlinedTextField"))
    }
}
