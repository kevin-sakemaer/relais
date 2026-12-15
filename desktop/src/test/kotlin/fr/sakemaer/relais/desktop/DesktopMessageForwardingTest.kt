package fr.sakemaer.relais.desktop

import androidx.compose.material3.Surface
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopInboundHandler
import fr.sakemaer.relais.desktop.engine.DesktopMessageForwarder
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.engine.DesktopOutboundDispatcher
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.messaging.domain.ForwardTarget
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.SharedReaction
import fr.sakemaer.relais.shared.ui.screens.SharedForwardPickerDialog
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalTestApi::class)
class DesktopMessageForwardingTest {

    private class MemWire(override val id: String) : RnsInterface {
        override val name = id
        override val kind = RnsInterface.Kind.TCP_CLIENT
        override val bitrateBps = 10_000_000L
        private val online = AtomicBoolean(false)
        override val isOnline: Boolean get() = online.get()
        override var txBytes = 0L
        override var rxBytes = 0L
        private val inbound = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = inbound.asSharedFlow()
        var peer: MemWire? = null
        override suspend fun start() { online.set(true) }
        override suspend fun stop() { online.set(false) }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            val target = peer ?: return false
            if (!target.isOnline) return false
            txBytes += frame.size
            target.rxBytes += frame.size
            return target.inbound.tryEmit(frame.copyOf())
        }
    }

    private data class Node(
        val db: DesktopDatabase,
        val idDao: DesktopIdentityNetworkDao,
        val contactsDao: DesktopContactsGroupsDao,
        val msgsDao: DesktopMessagesDao,
        val vault: DesktopVault,
        val engine: DesktopNodeEngine,
    )

    private lateinit var rootTemp: File

    @Before
    fun setUp() {
        rootTemp = Files.createTempDirectory("relais_forward_test_").toFile()
    }

    @After
    fun tearDown() {
        rootTemp.deleteRecursively()
    }

    private fun createNode(subDir: String, name: String): Node {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = File(rootTemp, subDir).path, osName = "Linux")
        val secrets = DesktopSecretStore(dirs, useOsBackend = false)
        val vault = DesktopVault(dirs, secrets)
        val db = DesktopDatabase(dirs)
        val idDao = DesktopIdentityNetworkDao(db, vault)
        val contactsDao = DesktopContactsGroupsDao(db, vault)
        val msgsDao = DesktopMessagesDao(db, vault, contactsDao)
        val inbound = DesktopInboundHandler(idDao, contactsDao, msgsDao, vault, DesktopPlatformActions(dirs))
        idDao.resolveOrCreateIdentity(name, onboardingDone = true)
        val engine = DesktopNodeEngine(idDao, contactsDao, msgsDao, vault, DesktopAudioPipeline(), inbound, enableNetworkSockets = false)
        return Node(db, idDao, contactsDao, msgsDao, vault, engine)
    }

    @Test
    fun cloneAttachmentRemainsIndependentAfterSourceDeletion() {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = File(rootTemp, "vault-clone").path, osName = "Linux")
        val vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
        val payload = "encrypted-media-payload".repeat(32).toByteArray()
        val orig = vault.saveAttachmentBytes(payload)
        val cloned = vault.cloneAttachment(orig)!!
        assertNotEquals(orig, cloned)
        vault.deleteAttachment(orig)
        assertArrayEquals(payload, vault.readAttachmentBytes(cloned))
    }

    @Test
    fun forwarderHandlesAllSevenUserKindsStripsRepliesRejectsGroupEventAndClonesPerTarget() = runBlocking {
        val alice = createNode("alice-local", "Alice")
        try {
            val outbound = DesktopOutboundDispatcher(alice.idDao, alice.contactsDao, alice.msgsDao, alice.vault)
            val bobDest = "11".repeat(16)
            val groupId = "22".repeat(16)
            val myDest = alice.idDao.getLocalIdentityRow()!!.lxmfDestHex
            alice.contactsDao.upsertContact(bobDest, "Bob", trustState = "TRUSTED")
            alice.contactsDao.upsertGroup(groupId, "Team", "ACTIVE", myDest)
            alice.contactsDao.addGroupMember(groupId, bobDest, "Bob")
            val targets = listOf(SharedConstants.SELF_NOTE_ID to false, bobDest to false, groupId to true)

            val fakeOgg = byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte(), 0, 2)
            val sources = listOf(
                SharedMessage("h_text", bobDest, false, bobDest, false, "Hello mesh", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, replyToHash = "orig_ref", replyQuote = "Quoted", timestampMs = 1_000L, reactions = listOf(SharedReaction(bobDest, "👍", 1_000L))),
                SharedMessage("h_img", bobDest, false, bobDest, false, "Pic", SharedMessageKind.IMAGE, SharedDeliveryState.DELIVERED, alice.vault.saveAttachmentBytes(byteArrayOf(1, 2, 3)), "image/jpeg", "pic.jpg", 3L, timestampMs = 2_000L),
                SharedMessage("h_vid", bobDest, false, bobDest, false, "Clip", SharedMessageKind.VIDEO, SharedDeliveryState.DELIVERED, alice.vault.saveAttachmentBytes(byteArrayOf(4, 5, 6)), "video/mp4", "clip.mp4", 3L, mediaDurationMs = 4_000L, timestampMs = 3_000L),
                SharedMessage("h_opus", bobDest, false, bobDest, false, "", SharedMessageKind.AUDIO, SharedDeliveryState.DELIVERED, alice.vault.saveAttachmentBytes(fakeOgg), "audio/ogg", "voice.ogg", fakeOgg.size.toLong(), mediaDurationMs = 1_500L, timestampMs = 4_000L),
                SharedMessage("h_mp3", bobDest, false, bobDest, false, "", SharedMessageKind.AUDIO, SharedDeliveryState.DELIVERED, alice.vault.saveAttachmentBytes(byteArrayOf(7, 8, 9)), "audio/mpeg", "track.mp3", 3L, timestampMs = 5_000L),
                SharedMessage("h_file", bobDest, false, bobDest, false, "", SharedMessageKind.FILE, SharedDeliveryState.DELIVERED, alice.vault.saveAttachmentBytes("pdf".toByteArray()), "application/pdf", "doc.pdf", 3L, timestampMs = 6_000L),
                SharedMessage("h_loc", bobDest, false, bobDest, false, "Camp", SharedMessageKind.LOCATION, SharedDeliveryState.DELIVERED, metadataJson = """{"lat":48.8566,"lon":2.3522,"alt":35.0,"acc":5.0,"ts":1700000000,"live":true}""", timestampMs = 7_000L),
                SharedMessage("h_card", bobDest, false, bobDest, false, "Peer", SharedMessageKind.CONTACT_CARD, SharedDeliveryState.DELIVERED, metadataJson = """{"dest":"${"33".repeat(16)}","name":"Carol","pk":"${"44".repeat(64)}","note":"Hi"}""", timestampMs = 8_000L),
            )
            sources.forEach { alice.msgsDao.upsertMessage(it) }
            alice.msgsDao.upsertMessage(SharedMessage("h_blank", groupId, true, bobDest, false, "   ", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = 9_000L))

            assertFalse(MessageForwardPolicy.canForward("GROUP_EVENT", "Joined", "", ""))
            assertEquals(0, DesktopMessageForwarder.forwardMessage(alice.msgsDao, alice.vault, outbound, myDest, null, null, "h_blank", targets))
            assertEquals(0, DesktopMessageForwarder.forwardMessage(alice.msgsDao, alice.vault, outbound, myDest, null, null, "missing_hash", targets))
            for (src in sources) {
                assertEquals(3, DesktopMessageForwarder.forwardMessage(alice.msgsDao, alice.vault, outbound, myDest, null, null, src.messageHash, targets))
            }

            val selfMsgs = alice.msgsDao.listMessages(SharedConstants.SELF_NOTE_ID)
            assertEquals(sources.size, selfMsgs.size)
            assertTrue(selfMsgs.all { it.outgoing && it.deliveryState == SharedDeliveryState.DELIVERED && it.replyToHash.isEmpty() && it.reactions.isEmpty() })
            val forwardedLoc = selfMsgs.first { it.kind == SharedMessageKind.LOCATION }
            assertTrue(forwardedLoc.metadataJson.contains(""""live":false"""))

            // Each target gets an independent cloned attachment file
            val bobImg = alice.msgsDao.listMessages(bobDest).first { it.messageHash != "h_img" && it.kind == SharedMessageKind.IMAGE }
            val grpImg = alice.msgsDao.listMessages(groupId).first { it.kind == SharedMessageKind.IMAGE }
            assertNotEquals(bobImg.attachmentPath, grpImg.attachmentPath)
            assertNotEquals("h_img", bobImg.messageHash)
        } finally {
            alice.db.close()
        }
    }

    @Test
    fun liveLoopbackDeliversForwardedTextImageLocationAndContactCardToRecipient() = runBlocking {
        val alice = createNode("alice-wire", "Alice")
        val bob = createNode("bob-wire", "Bob")
        try {
            alice.engine.startIfReady()
            bob.engine.startIfReady()
            val wireA = MemWire("a").apply { start() }
            val wireB = MemWire("b").apply { start() }
            wireA.peer = wireB; wireB.peer = wireA
            alice.engine.transport!!.registerInterface(wireA)
            bob.engine.transport!!.registerInterface(wireB)

            val bobHex = bob.idDao.getLocalIdentityRow()!!.lxmfDestHex
            val bobPk = bob.idDao.getLocalIdentityRow()!!.publicKeyHex
            val aliceHex = alice.idDao.getLocalIdentityRow()!!.lxmfDestHex
            val alicePk = alice.idDao.getLocalIdentityRow()!!.publicKeyHex
            alice.contactsDao.upsertContact(bobHex, "Bob", publicKeyHex = bobPk, trustState = "TRUSTED")
            bob.contactsDao.upsertContact(aliceHex, "Alice", publicKeyHex = alicePk, trustState = "TRUSTED")
            alice.engine.router?.announce()
            bob.engine.router?.announce()
            delay(150L)

            val imgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
            val orig = listOf(
                SharedMessage("s1", SharedConstants.SELF_NOTE_ID, false, aliceHex, true, "Fwd hello", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = 1_000L),
                SharedMessage("s2", SharedConstants.SELF_NOTE_ID, false, aliceHex, true, "Fwd pic", SharedMessageKind.IMAGE, SharedDeliveryState.DELIVERED, alice.vault.saveAttachmentBytes(imgBytes), "image/jpeg", "p.jpg", imgBytes.size.toLong(), timestampMs = 2_000L),
                SharedMessage("s3", SharedConstants.SELF_NOTE_ID, false, aliceHex, true, "Base", SharedMessageKind.LOCATION, SharedDeliveryState.DELIVERED, metadataJson = """{"lat":45.0,"lon":3.0,"live":true}""", timestampMs = 3_000L),
                SharedMessage("s4", SharedConstants.SELF_NOTE_ID, false, aliceHex, true, "Carol", SharedMessageKind.CONTACT_CARD, SharedDeliveryState.DELIVERED, metadataJson = """{"dest":"$bobHex","name":"BobCard","pk":"$bobPk"}""", timestampMs = 4_000L),
            )
            orig.forEach { alice.msgsDao.upsertMessage(it) }
            for (m in orig) {
                assertEquals(1, alice.engine.forwardPrepared(m.messageHash, listOf(bobHex to false)))
            }

            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline && bob.msgsDao.listMessages(aliceHex).size < 4) delay(50L)
            val rx = bob.msgsDao.listMessages(aliceHex)
            assertEquals(4, rx.size)
            assertTrue(rx.any { it.kind == SharedMessageKind.TEXT && it.body == "Fwd hello" })
            assertTrue(rx.any { it.kind == SharedMessageKind.IMAGE && bob.vault.readAttachmentBytes(it.attachmentPath)?.contentEquals(imgBytes) == true })
            assertTrue(rx.any { it.kind == SharedMessageKind.LOCATION && it.metadataJson.contains(""""live":false""") })
            assertTrue(rx.any { it.kind == SharedMessageKind.CONTACT_CARD && it.metadataJson.contains(bobHex) })
        } finally {
            alice.engine.shutdown()
            bob.engine.shutdown()
            alice.db.close()
            bob.db.close()
        }
    }

    @Test
    fun sharedForwardPickerDialogSupportsSearchAndMultiSelection() {
        var confirmed: List<ForwardTarget> = emptyList()
        DesktopComposeUiTest(width = 640, height = 560, density = Density(1f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface {
                        SharedForwardPickerDialog(
                            targets = listOf(
                                ForwardTarget(SharedConstants.SELF_NOTE_ID, isGroup = false, displayName = "Note to Self"),
                                ForwardTarget("aa".repeat(16), isGroup = false, displayName = "Alice"),
                                ForwardTarget("bb".repeat(16), isGroup = true, displayName = "Field Team", subtitle = "Group"),
                            ),
                            previewText = "Check this photo",
                            onConfirm = { confirmed = it },
                            onDismiss = {},
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Alice").performClick()
            waitForIdle()
            onNodeWithText("Forward (1)").assertExists()
            onNodeWithText("Field Team").performClick()
            waitForIdle()
            onNode(hasSetTextAction()).performTextInput("Field")
            waitForIdle()
            onNodeWithText("Alice").assertDoesNotExist()
            onNodeWithText("Field Team").assertExists()
            onNodeWithText("Forward (2)").performClick()
            waitForIdle()
            assertEquals(2, confirmed.size)
        }
    }
}
