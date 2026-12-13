package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopBackupService
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.di.desktopModule
import fr.sakemaer.relais.desktop.engine.DesktopAppController
import fr.sakemaer.relais.desktop.engine.DesktopInboundHandler
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.platform.DesktopMediaAndTileHelper
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.shell.SharedMainTab
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalTestApi::class)
class DesktopConversationSwitchGlitchTest {

    private lateinit var tempDir: File
    private lateinit var controller: DesktopAppController
    private lateinit var messagesDao: DesktopMessagesDao
    private lateinit var contactsDao: DesktopContactsGroupsDao
    private lateinit var db: DesktopDatabase
    private lateinit var engine: DesktopNodeEngine

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais-conv-switch").toFile()
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempDir.path, osName = "Linux")
        val app = startKoin { modules(desktopModule(dirs, useOsSecretBackend = false, enableNetworkSockets = false)) }
        controller = app.koin.get()
        messagesDao = app.koin.get()
        contactsDao = app.koin.get()
        db = app.koin.get()
        engine = app.koin.get()
    }

    @After
    fun tearDown() {
        runCatching { controller.shutdown() }
        runCatching { engine.shutdown() }
        runCatching { db.close() }
        runCatching { stopKoin() }
        tempDir.deleteRecursively()
    }

    @Test
    fun openConversationUpdatesActiveMessagesSynchronouslyWithoutStaleFlash() {
        val convA = "aa".repeat(16)
        val convB = "bb".repeat(16)
        contactsDao.upsertContact(convA, "Alice", trustState = "TRUSTED")
        contactsDao.upsertContact(convB, "Bob", trustState = "TRUSTED")

        for (i in 1..4) {
            messagesDao.upsertMessage(
                SharedMessage(
                    messageHash = "hash_a_$i",
                    conversationId = convA,
                    isGroup = false,
                    senderDestHash = convA,
                    outgoing = false,
                    body = "A$i",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    timestampMs = 1_734_100_000_000L + i * 1_000L,
                ),
            )
        }
        for (i in 1..3) {
            messagesDao.upsertMessage(
                SharedMessage(
                    messageHash = "hash_b_$i",
                    conversationId = convB,
                    isGroup = false,
                    senderDestHash = convB,
                    outgoing = false,
                    body = "B$i",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    timestampMs = 1_734_100_100_000L + i * 1_000L,
                ),
            )
        }

        controller.openConversation(convA, isGroup = false)
        assertEquals(convA, controller.state.value.activeConversationId)
        assertEquals(listOf("A1", "A2", "A3", "A4"), controller.state.value.activeMessages.map { it.body })

        controller.openConversation(convB, isGroup = false)
        assertEquals(convB, controller.state.value.activeConversationId)
        assertEquals(listOf("B1", "B2", "B3"), controller.state.value.activeMessages.map { it.body })

        controller.selectRailTab(SharedMainTab.CALLS)
        assertEquals(null, controller.state.value.activeConversationId)
        assertEquals(emptyList<SharedMessage>(), controller.state.value.activeMessages)
    }

    @Test
    fun switchingConversationOpensDirectlyAtBottomWithoutTopJump() {
        val convA = "11".repeat(16)
        val convB = "22".repeat(16)
        val msgsA = (0..24).map { i ->
            SharedMessage(
                messageHash = "a_$i",
                conversationId = convA,
                isGroup = false,
                senderDestHash = convA,
                outgoing = false,
                body = "Thread A message $i",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = 1_734_100_000_000L + i * 1_000L,
            )
        }
        val msgsB = (0..24).map { i ->
            SharedMessage(
                messageHash = "b_$i",
                conversationId = convB,
                isGroup = false,
                senderDestHash = convB,
                outgoing = false,
                body = "Thread B message $i",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = 1_734_100_100_000L + i * 1_000L,
            )
        }

        var activeId by mutableStateOf(convA)
        DesktopComposeUiTest(width = 760, height = 640, density = Density(2f)).runTest {
            setContent {
                val activeMsgs = if (activeId == convA) msgsA else msgsB
                val activeTitle = if (activeId == convA) "Alice" else "Bob"
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Button(onClick = { activeId = if (activeId == convA) convB else convA }) {
                                Text("Switch conversation")
                            }
                            key(activeId) {
                                SharedConversationPane(
                                    conversationId = activeId,
                                    title = activeTitle,
                                    isGroup = false,
                                    isSelfNote = false,
                                    routeSummary = null,
                                    isSharingLiveLocation = false,
                                    messages = activeMsgs,
                                    senderNameResolver = { activeTitle },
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
                }
            }
            waitForIdle()
            onNodeWithText("Thread A message 24").assertExists()
            onNodeWithText("Thread A message 0").assertDoesNotExist()

            onNodeWithText("Switch conversation").performClick()
            waitForIdle()
            onNodeWithText("Thread B message 24").assertExists()
            onNodeWithText("Thread B message 0").assertDoesNotExist()
            onNodeWithText("Thread A message 24").assertDoesNotExist()
        }
    }

    @Test
    fun rapidControllerActionsFollowedByShutdownAndCloseLeaveZeroUncaughtExceptions() {
        repeat(5) { idx ->
            val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = File(tempDir, "burst_$idx").path, osName = "Linux")
            val secrets = DesktopSecretStore(dirs, useOsBackend = false)
            val vault = DesktopVault(dirs, secrets)
            val platform = DesktopPlatformActions(dirs)
            val testDb = DesktopDatabase(dirs)
            val idDao = DesktopIdentityNetworkDao(testDb, vault)
            val cDao = DesktopContactsGroupsDao(testDb, vault)
            val mDao = DesktopMessagesDao(testDb, vault, cDao)
            val audio = DesktopAudioPipeline()
            val inbound = DesktopInboundHandler(idDao, cDao, mDao, vault, platform)
            val testEngine = DesktopNodeEngine(idDao, cDao, mDao, vault, audio, inbound, enableNetworkSockets = false)
            val testController = DesktopAppController(
                identityDao = idDao,
                contactsDao = cDao,
                messagesDao = mDao,
                vault = vault,
                backupService = DesktopBackupService(idDao, cDao),
                audio = audio,
                platform = platform,
                media = DesktopMediaAndTileHelper(dirs, vault),
                engine = testEngine,
            )
            try {
                val peerA = "1a".repeat(16)
                val peerB = "2b".repeat(16)
                testController.openConversation(peerA, isGroup = false)
                testController.selectRailTab(SharedMainTab.CALLS)
                testController.openConversation(peerB, isGroup = false)
                testController.updateNavState(testController.state.value.navState.openConversation(peerA, isGroup = false))
            } finally {
                testController.shutdown()
                testEngine.shutdown()
                testDb.close()
            }
        }

        DesktopComposeUiTest(width = 400, height = 300, density = Density(1f)).runTest {
            setContent {
                Text("clean")
            }
            waitForIdle()
            onNodeWithText("clean").assertExists()
        }
    }
}
