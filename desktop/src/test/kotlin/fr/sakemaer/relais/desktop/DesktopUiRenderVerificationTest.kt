package fr.sakemaer.relais.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.use
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.di.desktopModule
import fr.sakemaer.relais.desktop.engine.DesktopAppController
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.engine.DesktopUiState
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.ui.DesktopRootContent
import fr.sakemaer.relais.shared.core.SharedAppSettings
import fr.sakemaer.relais.shared.core.SharedCallRecord
import fr.sakemaer.relais.shared.core.SharedConnectivityBadge
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedConversationItem
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.SharedRuntimeSnapshot
import fr.sakemaer.relais.shared.ui.shell.SharedActiveConversation
import fr.sakemaer.relais.shared.ui.shell.SharedMainTab
import fr.sakemaer.relais.shared.ui.shell.SharedNavState
import fr.sakemaer.relais.shared.ui.shell.SharedOverlay
import fr.sakemaer.relais.shared.ui.shell.SharedSettingsSubRoute
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import java.io.File
import java.nio.file.Files

class DesktopUiRenderVerificationTest {

    private lateinit var tempDir: File
    private lateinit var controller: DesktopAppController
    private lateinit var db: DesktopDatabase
    private lateinit var engine: DesktopNodeEngine

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais-ui-render").toFile()
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempDir.path, osName = "Linux")
        val app = startKoin { modules(desktopModule(dirs, useOsSecretBackend = false, enableNetworkSockets = false)) }
        controller = app.koin.get()
        db = app.koin.get()
        engine = app.koin.get()
    }

    @After
    fun tearDown() {
        runCatching { engine.shutdown() }
        runCatching { db.close() }
        runCatching { stopKoin() }
        tempDir.deleteRecursively()
    }

    @Test
    fun renderAllTabletParityDesktopScreensToPng() {
        val outDir = File("build/ui-snapshots").apply { mkdirs() }
        val peerDest = "11".repeat(16)
        val myDest = "22".repeat(16)
        val peer = SharedContact(destHash = peerDest, displayName = "Alice")
        val msg1 = SharedMessage(
            messageHash = "m1", conversationId = peerDest, isGroup = false,
            senderDestHash = peerDest, outgoing = false, body = "Salut depuis Sideband !",
            kind = SharedMessageKind.TEXT, deliveryState = SharedDeliveryState.DELIVERED,
            timestampMs = System.currentTimeMillis() - 60_000L,
        )
        val msg2 = SharedMessage(
            messageHash = "m2", conversationId = peerDest, isGroup = false,
            senderDestHash = myDest, outgoing = true, body = "Parfait, client Desktop Linux prêt !",
            kind = SharedMessageKind.TEXT, deliveryState = SharedDeliveryState.DELIVERED,
            timestampMs = System.currentTimeMillis() - 10_000L, peerReadAtMs = System.currentTimeMillis(),
        )
        val chats = listOf(
            SharedConversationItem(peerDest, "Alice", false, msg2, 0, msg2.timestampMs, isPinned = true),
            SharedConversationItem(SharedConstants.SELF_NOTE_ID, "Note to Self", false, null, 0, 1L, isSelfNote = true),
        )
        val baseRuntime = SharedRuntimeSnapshot(
            nodeRunning = true, onboardingDone = true, displayName = "Bob",
            identityHashHex = myDest, lxmfDestHex = myDest, publicKeyHex = "ab".repeat(64),
            connectivityBadge = SharedConnectivityBadge.CONNECTED,
        )
        val settings = SharedAppSettings(displayName = "Bob")

        renderSnapshot(
            File(outDir, "desktop_01_onboarding.png"),
            DesktopUiState(runtime = baseRuntime.copy(onboardingDone = false), settings = settings),
        )
        renderSnapshot(
            File(outDir, "desktop_02_4pane_chat_inspector.png"),
            DesktopUiState(
                runtime = baseRuntime,
                settings = settings,
                chats = chats,
                trustedContacts = listOf(peer),
                activeMessages = listOf(msg1, msg2),
                navState = SharedNavState(
                    selectedTab = SharedMainTab.MESSAGES,
                    activeConversation = SharedActiveConversation(peerDest, false),
                    overlay = SharedOverlay.ContactProfile(peerDest),
                ),
            ),
        )
        renderSnapshot(
            File(outDir, "desktop_03_calls.png"),
            DesktopUiState(
                runtime = baseRuntime,
                settings = settings,
                chats = chats,
                calls = listOf(SharedCallRecord(1L, peerDest, myDest, "Alice", "OUTGOING", System.currentTimeMillis() - 120_000L, 42, "ENDED", true)),
                navState = SharedNavState(selectedTab = SharedMainTab.CALLS),
            ),
        )
        renderSnapshot(
            File(outDir, "desktop_04_settings.png"),
            DesktopUiState(
                runtime = baseRuntime,
                settings = settings,
                navState = SharedNavState(overlay = SharedOverlay.Settings(SharedSettingsSubRoute.MAIN)),
            ),
        )
        renderSnapshot(
            File(outDir, "desktop_05_qr.png"),
            DesktopUiState(
                runtime = baseRuntime,
                settings = settings,
                navState = SharedNavState(overlay = SharedOverlay.Qr(0)),
            ),
        )

        outDir.listFiles().orEmpty().forEach { f ->
            assertTrue("Rendered screenshot missing or empty: ${f.name}", f.isFile && f.length() > 10_000L)
        }
    }

    private fun renderSnapshot(outFile: File, state: DesktopUiState) {
        @Suppress("OPT_IN_USAGE")
        val scene = ImageComposeScene(width = 1280, height = 800) {
            DesktopRootContent(state = state, controller = controller)
        }
        scene.use {
            val img = it.render()
            val data = img.encodeToData(EncodedImageFormat.PNG)!!
            outFile.writeBytes(data.bytes)
        }
    }
}
