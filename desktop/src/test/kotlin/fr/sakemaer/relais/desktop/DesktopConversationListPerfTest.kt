package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesktopConversationListPerfTest {

    @Test
    fun batchedListConversationsAndBoundedListMessagesPreserveAccuracyAtSpeed() {
        val tmpRoot = Files.createTempDirectory("relais-conv-perf").toFile()
        try {
            val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tmpRoot.path, osName = "Linux")
            val secrets = DesktopSecretStore(dirs, useOsBackend = false)
            val vault = DesktopVault(dirs, secrets)
            val db = DesktopDatabase(dirs)
            val contactsDao = DesktopContactsGroupsDao(db, vault)
            val messagesDao = DesktopMessagesDao(db, vault, contactsDao)

            val selfMsg = SharedMessage(
                messageHash = "self_1",
                conversationId = SharedConstants.SELF_NOTE_ID,
                isGroup = false,
                senderDestHash = "00".repeat(16),
                outgoing = true,
                body = "Remember note",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = 10_000L,
            )
            messagesDao.upsertMessage(selfMsg)

            val baseTs = 1_734_200_000_000L
            for (peerIdx in 0 until 15) {
                val peerDest = "%02x".format(peerIdx + 1).repeat(16)
                contactsDao.upsertContact(peerDest, "Peer $peerIdx", trustState = "TRUSTED")
                for (msgIdx in 0 until 40) {
                    val incoming = msgIdx % 2 == 0
                    val unread = incoming && msgIdx >= 34 // 3 unread per peer (indices 34, 36, 38)
                    val m = SharedMessage(
                        messageHash = "msg_${peerIdx}_$msgIdx",
                        conversationId = peerDest,
                        isGroup = false,
                        senderDestHash = if (incoming) peerDest else "00".repeat(16),
                        outgoing = !incoming,
                        body = "Body $peerIdx #$msgIdx",
                        kind = SharedMessageKind.TEXT,
                        deliveryState = SharedDeliveryState.DELIVERED,
                        timestampMs = baseTs + peerIdx * 100_000L + msgIdx * 1_000L,
                    )
                    messagesDao.upsertMessage(m, readAtMs = if (unread) 0L else baseTs + 1L)
                }
            }

            val groupId = "gg".repeat(16).replace('g', 'a')
            contactsDao.upsertGroup(groupId, "Mesh Team", "ACTIVE")
            messagesDao.upsertMessage(
                SharedMessage(
                    messageHash = "grp_1",
                    conversationId = groupId,
                    isGroup = true,
                    senderDestHash = "01".repeat(16),
                    outgoing = false,
                    body = "Group ping",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    timestampMs = baseTs + 5_000_000L,
                ),
                readAtMs = 0L,
            )

            val pendingDest = "ee".repeat(16)
            contactsDao.upsertContact(pendingDest, "Stranger", trustState = "REQUEST_PENDING")
            messagesDao.upsertMessage(
                SharedMessage(
                    messageHash = "req_1",
                    conversationId = pendingDest,
                    isGroup = false,
                    senderDestHash = pendingDest,
                    outgoing = false,
                    body = "",
                    kind = SharedMessageKind.IMAGE,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    timestampMs = baseTs + 1_000L,
                ),
                readAtMs = 0L,
            )

            val startNs = System.nanoTime()
            val conversations = messagesDao.listConversations(includePendingRequests = false)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

            assertEquals(17, conversations.size) // self note + 15 peers + 1 group
            assertEquals("Mesh Team", conversations.first().title)
            assertEquals(1, conversations.first().unreadCount)
            val selfItem = conversations.first { it.isSelfNote }
            assertEquals("Remember note", selfItem.lastMessage?.body)
            assertEquals(0, selfItem.unreadCount)

            val peer0 = conversations.first { it.title == "Peer 0" }
            assertEquals("Body 0 #39", peer0.lastMessage?.body)
            assertEquals(3, peer0.unreadCount)

            val bounded = messagesDao.listMessages("01".repeat(16), limit = 25)
            assertEquals(25, bounded.size)
            assertEquals("Body 0 #15", bounded.first().body)
            assertEquals("Body 0 #39", bounded.last().body)

            val pending = messagesDao.listPendingRequests()
            assertEquals(1, pending.size)
            assertTrue(pending.single().hadHiddenMedia)
            assertTrue("Expected < 1500 ms, took $elapsedMs ms", elapsedMs < 1_500L)

            db.close()
        } finally {
            tmpRoot.deleteRecursively()
        }
    }
}
