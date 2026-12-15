package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopInboundHandler
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

class DesktopNotificationsAntiRegressionTest {

    private lateinit var tempDir: File
    private lateinit var db: DesktopDatabase
    private lateinit var vault: DesktopVault
    private lateinit var idDao: DesktopIdentityNetworkDao
    private lateinit var contactsDao: DesktopContactsGroupsDao
    private lateinit var messagesDao: DesktopMessagesDao
    private lateinit var transport: RnsTransport
    private lateinit var router: LxmfRouter
    private lateinit var handler: DesktopInboundHandler
    private val dispatched = CopyOnWriteArrayList<Triple<String, String, String>>()
    private var focused = false
    private var visibleConv: String? = null

    private val aliceHash = "aa".repeat(16)
    private val aliceBytes = RelaisCryptoPrimitives.hexToBytes(aliceHash)
    private val myHash = "bb".repeat(16)
    private val myBytes = RelaisCryptoPrimitives.hexToBytes(myHash)

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais_desktop_notif_test_").toFile()
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempDir.path, osName = "Linux")
        db = DesktopDatabase(dirs)
        vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
        idDao = DesktopIdentityNetworkDao(db, vault)
        contactsDao = DesktopContactsGroupsDao(db, vault)
        messagesDao = DesktopMessagesDao(db, vault, contactsDao)
        contactsDao.upsertContact(aliceHash, "Alice", trustState = "TRUSTED")
        transport = RnsTransport()
        router = LxmfRouter(transport, RnsIdentity.generate(), "Me")
        val platform = DesktopPlatformActions(dirs, notificationsEnabled = true) { title, body, _, syncKey ->
            dispatched += Triple(title, body, syncKey)
        }
        handler = DesktopInboundHandler(idDao, contactsDao, messagesDao, vault, platform).apply {
            isWindowFocusedProvider = { focused }
            visibleConversationIdProvider = { visibleConv }
        }
    }

    @After
    fun tearDown() {
        transport.shutdown()
        db.close()
        tempDir.deleteRecursively()
    }

    private fun fakeMessage(hashHex: String, content: String, timestampMs: Long, fields: Map<Int, Any?> = emptyMap()) = LxmfMessage(
        destinationHash = myBytes,
        sourceHash = aliceBytes,
        timestampSeconds = timestampMs / 1000.0,
        title = "",
        content = content,
        fields = fields,
        messageHash = RelaisCryptoPrimitives.hexToBytes(hashHex),
        signatureValid = true,
    )

    @Test
    fun oldMessagesStoredUnreadWithoutOsPopup() {
        focused = false
        val threeDaysAgo = System.currentTimeMillis() - 3L * 86_400_000L
        handler.handleInboundLxmf(fakeMessage("11".repeat(32), "Old propagated note", threeDaysAgo), router) {}
        assertEquals(1, messagesDao.listMessages(aliceHash).size)
        assertEquals(0L, messagesDao.listMessages(aliceHash).single().readAtMs)
        assertTrue("Multi-day-old message must not fire an OS notification", dispatched.isEmpty())
    }

    @Test
    fun unfocusedFreshFiresCompactedPopupFocusedActiveOrMutedSuppressesPopup() {
        val now = System.currentTimeMillis()
        focused = false
        val longBody = "Hello\nworld! " + "a".repeat(200)
        handler.handleInboundLxmf(fakeMessage("21".repeat(32), longBody, now), router) {}
        assertEquals(1, dispatched.size)
        assertFalse(dispatched[0].second.contains('\n'))
        assertTrue(dispatched[0].second.length <= 140)
        assertEquals(aliceHash, dispatched[0].third)

        messagesDao.markConversationRead(aliceHash)
        val savedReadAt = messagesDao.listMessages(aliceHash).single().readAtMs
        assertTrue(savedReadAt > 0L)
        dispatched.clear()
        handler.handleInboundLxmf(fakeMessage("21".repeat(32), longBody, now), router) {}
        assertEquals(savedReadAt, messagesDao.listMessages(aliceHash).single().readAtMs)
        assertTrue(dispatched.isEmpty())

        focused = true
        visibleConv = aliceHash
        handler.handleInboundLxmf(fakeMessage("22".repeat(32), "Same chat open", System.currentTimeMillis()), router) {}
        assertTrue(dispatched.isEmpty())

        focused = false
        messagesDao.setPref(aliceHash, "muted", true)
        handler.handleInboundLxmf(fakeMessage("23".repeat(32), "Muted ping", System.currentTimeMillis()), router) {}
        assertTrue(dispatched.isEmpty())
    }

    @Test
    fun orphanAndDuplicateReactionsSuppressedAndWireHashResolved() {
        focused = false
        val now = System.currentTimeMillis()
        val msgHash = "31".repeat(32)
        val wireHash = "32".repeat(32)
        handler.handleInboundLxmf(fakeMessage("41".repeat(32), "", now, LxmfInteractionCodec.encodeReactionFields(msgHash, "👍", false)), router) {}
        assertTrue(dispatched.isEmpty())

        handler.handleInboundLxmf(fakeMessage(msgHash, "Target", now), router) {}
        messagesDao.linkWireHash(wireHash, msgHash, aliceHash)
        dispatched.clear()

        handler.handleInboundLxmf(fakeMessage("42".repeat(32), "", System.currentTimeMillis(), LxmfInteractionCodec.encodeReactionFields(wireHash, "👍", false)), router) {}
        assertEquals(1, dispatched.size)
        assertEquals(1, messagesDao.listMessages(aliceHash).single().reactions.size)

        dispatched.clear()
        handler.handleInboundLxmf(fakeMessage("43".repeat(32), "", System.currentTimeMillis(), LxmfInteractionCodec.encodeReactionFields(wireHash, "👍", false)), router) {}
        assertTrue(dispatched.isEmpty())
    }

    @Test
    fun activeGroupReInviteAndTransientIdPersistenceWorkCorrectly() {
        focused = false
        val gid = "cc".repeat(16)
        contactsDao.upsertGroup(gid, "Mesh Team", "ACTIVE", aliceHash)
        val inviteFields = LxmfGroupCodec.encodeFields(
            LxmfGroupCodec.GroupEnvelope(
                groupIdHex = gid,
                action = LxmfGroupCodec.GroupAction.INVITE,
                groupName = "Mesh Team",
                members = listOf(LxmfGroupCodec.GroupMemberDescriptor(aliceHash, "Alice")),
            ),
        )
        handler.handleInboundLxmf(fakeMessage("51".repeat(32), "", System.currentTimeMillis(), inviteFields), router) {}
        assertEquals("ACTIVE", contactsDao.getGroup(gid)?.membershipState)
        assertTrue("Re-invite to an already active group must not notify", dispatched.isEmpty())

        val freshGid = "dd".repeat(16)
        val freshInvite = LxmfGroupCodec.encodeFields(
            LxmfGroupCodec.GroupEnvelope(freshGid, LxmfGroupCodec.GroupAction.INVITE, "New Group", listOf(LxmfGroupCodec.GroupMemberDescriptor(aliceHash, "Alice"))),
        )
        handler.handleInboundLxmf(fakeMessage("52".repeat(32), "", System.currentTimeMillis(), freshInvite), router) {}
        assertEquals("PENDING_INVITE", contactsDao.getGroup(freshGid)?.membershipState)
        assertEquals(1, dispatched.size)

        val oldTid = "e1".repeat(32)
        val newTid = "e2".repeat(32)
        messagesDao.recordKnownTransientId(oldTid, 1_000L)
        messagesDao.recordKnownTransientId(newTid, System.currentTimeMillis())
        assertTrue(messagesDao.hasKnownTransientId(oldTid))
        assertEquals(1, messagesDao.pruneKnownTransientIds(10_000L))
        assertFalse(messagesDao.hasKnownTransientId(oldTid))
        assertTrue(messagesDao.hasKnownTransientId(newTid))
    }
}
