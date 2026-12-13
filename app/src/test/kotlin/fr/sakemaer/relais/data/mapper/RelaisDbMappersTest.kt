package fr.sakemaer.relais.data.mapper

import fr.sakemaer.relais.data.db.AnnounceRow
import fr.sakemaer.relais.data.db.CallHistoryRow
import fr.sakemaer.relais.data.db.ContactRow
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ConversationPrefsRow
import fr.sakemaer.relais.data.db.ConversationType
import fr.sakemaer.relais.data.db.DeliveryState
import fr.sakemaer.relais.data.db.GroupMemberRow
import fr.sakemaer.relais.data.db.GroupMembershipState
import fr.sakemaer.relais.data.db.GroupRow
import fr.sakemaer.relais.data.db.InterfaceConfigRow
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessageRow
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.NomadBookmarkRow
import fr.sakemaer.relais.data.db.ReactionRow
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.groups.domain.model.GroupMembershipStatus
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageConversationType
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.service.RelaisRuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelaisDbMappersTest {

    @Test
    fun contactAndGroupMappersPreserveAllFieldsAndEnumVariants() {
        for (dbTrust in ContactTrustState.entries) {
            val domainTrust = dbTrust.toDomain()
            assertEquals(dbTrust, domainTrust.toDb())
        }
        assertEquals(ContactTrustLevel.TRUSTED, ContactTrustState.TRUSTED.toDomain())

        val contact = ContactRow(
            destHash = "dest1",
            displayName = "Alice Custom",
            avatarPath = "/a.png",
            identityHash = "id1",
            publicKeyHex = "pk1",
            trustState = ContactTrustState.TRUSTED,
            verifiedAtMs = 10L,
            createdAtMs = 20L,
            updatedAtMs = 30L,
            supportsReadReceipts = true,
            announcedName = "Alice Announced",
            customName = "Alice Custom",
        ).toDomain()
        assertEquals("dest1", contact.destHash)
        assertEquals("Alice Announced", contact.announcedName)
        assertTrue(contact.supportsReadReceipts)

        assertEquals(GroupMembershipStatus.INVITED, GroupMembershipState.INVITED.toDomain())
        assertEquals(GroupMembershipStatus.JOINED, GroupMembershipState.JOINED.toDomain())
        assertEquals(GroupMembershipStatus.LEFT, GroupMembershipState.LEFT.toDomain())

        val group = GroupRow(
            groupId = "grp1",
            name = "Mesh Team",
            avatarPath = "",
            membershipState = GroupMembershipState.JOINED,
            invitedByHash = "inv1",
            createdAtMs = 100L,
            updatedAtMs = 200L,
            supportsReadReceipts = true,
        ).toDomain()
        assertEquals(GroupMembershipStatus.JOINED, group.membershipStatus)
        assertEquals("Mesh Team", group.name)

        val member = GroupMemberRow("grp1", "m1", "Bob", "pk2", true).toDomain()
        assertEquals("Bob", member.displayName)
        assertTrue(member.active)
    }

    @Test
    fun messageReactionPrefsAndSummaryMappersPreserveAllFields() {
        assertEquals(MessageConversationType.DIRECT, ConversationType.DIRECT.toDomain())
        assertEquals(MessageConversationType.GROUP, ConversationType.GROUP.toDomain())
        MessageKind.entries.forEach { assertEquals(it.name, it.toDomain().name) }
        DeliveryState.entries.forEach { assertEquals(it.name, it.toDomain().name) }
        assertEquals(MessageContentKind.IMAGE, MessageKind.IMAGE.toDomain())
        assertEquals(MessageDeliveryStatus.DELIVERED, DeliveryState.DELIVERED.toDomain())

        val row = MessageRow(
            messageHash = "mh1",
            conversationId = "cid1",
            conversationType = ConversationType.GROUP,
            senderDestHash = "s1",
            outgoing = true,
            body = "hello",
            messageKind = MessageKind.FILE,
            deliveryState = DeliveryState.SENT_RELAY,
            attachmentPath = "att/1",
            attachmentMime = "application/pdf",
            attachmentName = "doc.pdf",
            attachmentSizeBytes = 1234L,
            mediaDurationMs = 56L,
            metadataJson = "{\"k\":1}",
            replyToHash = "r1",
            replyQuote = "quote",
            timestampMs = 500L,
            readAtMs = 600L,
            deliveredAtMs = 700L,
            peerReadAtMs = 800L,
        )
        val msg = row.toDomain()
        assertEquals("doc.pdf", msg.attachmentName)
        assertEquals(800L, msg.peerReadAtMs)

        val reaction = ReactionRow("mh1", "cid1", "s1", "👍", 900L).toDomain()
        assertEquals("👍", reaction.emoji)

        val prefs = ConversationPrefsRow("cid1", archived = false, pinned = true, muted = true, updatedAtMs = 1L).toDomain()
        assertTrue(prefs.pinned && prefs.muted)

        val summaryWithMsg = MessagesAndQueueDao.ConversationSummary("cid1", ConversationType.DIRECT, row, 2).toDomain()
        assertEquals(2, summaryWithMsg.unreadCount)
        assertEquals("mh1", summaryWithMsg.lastMessage?.messageHash)

        val summaryNoMsg = MessagesAndQueueDao.ConversationSummary("cid2", ConversationType.DIRECT, null, 0).toDomain()
        assertNull(summaryNoMsg.lastMessage)
    }

    @Test
    fun networkInterfaceCallHistoryAndNomadMappersRoundTrip() {
        val cfg = InterfaceConfigRow("id1", "TCP_CLIENT", "Sydney", true, "syd.relais", 4242)
        assertEquals(cfg, cfg.toDomain().toDb())

        val status = RelaisRuntimeState.InterfaceStatus("id1", "Sydney", "TCP_CLIENT", true, 10L, 20L, null).toDomain()
        assertEquals("Sydney", status.name)
        assertNull(status.warning)

        val announce = AnnounceRow("d1", "i1", "pk1", "Node", "lxmf.delivery", 2, "TCP", 99L).toDomain()
        assertEquals(2, announce.hops)

        val call = CallHistoryRow(7L, "d1", "i1", "Alice", "OUTGOING", 100L, 45, "ENDED", true).toDomain()
        assertEquals(45, call.durationSec)

        val bookmark = NomadBookmarkRow("n1", "/page/index.mu", "Home", 12L).toDomain()
        assertEquals("/page/index.mu", bookmark.path)
    }
}
