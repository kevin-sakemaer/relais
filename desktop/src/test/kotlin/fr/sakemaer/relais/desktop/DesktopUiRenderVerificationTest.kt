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
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryExtras
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryReading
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
import fr.sakemaer.relais.shared.core.SharedTelemetryOverview
import fr.sakemaer.relais.shared.ui.screens.SharedChatsListPane
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.screens.SharedTelemetryDialog
import fr.sakemaer.relais.shared.ui.shell.SharedActiveConversation
import fr.sakemaer.relais.shared.ui.shell.SharedMainTab
import fr.sakemaer.relais.shared.ui.shell.SharedNavState
import fr.sakemaer.relais.shared.ui.shell.SharedSettingsSubRoute
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertEquals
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
        runCatching { controller.shutdown() }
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
            senderDestHash = peerDest, outgoing = false, body = "Hey from Sideband!",
            kind = SharedMessageKind.TEXT, deliveryState = SharedDeliveryState.DELIVERED,
            timestampMs = System.currentTimeMillis() - 60_000L,
        )
        val msg2 = SharedMessage(
            messageHash = "m2", conversationId = peerDest, isGroup = false,
            senderDestHash = myDest, outgoing = true, body = "Awesome, Linux Desktop client is ready!",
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
                    overlay = RelaisOverlayDestination.ContactProfile(peerDest),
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
                navState = SharedNavState(overlay = RelaisOverlayDestination.Settings(SharedSettingsSubRoute.MAIN)),
            ),
        )
        renderSnapshot(
            File(outDir, "desktop_04b_changelog.png"),
            DesktopUiState(
                runtime = baseRuntime,
                settings = settings,
                navState = SharedNavState(overlay = RelaisOverlayDestination.Settings(SharedSettingsSubRoute.CHANGELOG)),
            ),
        )
        renderSnapshot(
            File(outDir, "desktop_04c_licenses.png"),
            DesktopUiState(
                runtime = baseRuntime,
                settings = settings,
                navState = SharedNavState(overlay = RelaisOverlayDestination.Settings(SharedSettingsSubRoute.LICENSES)),
            ),
        )
        renderSnapshot(
            File(outDir, "desktop_04d_privacy.png"),
            DesktopUiState(
                runtime = baseRuntime,
                settings = settings,
                navState = SharedNavState(overlay = RelaisOverlayDestination.Settings(SharedSettingsSubRoute.PRIVACY)),
            ),
        )
        renderSnapshot(
            File(outDir, "desktop_04e_backup.png"),
            DesktopUiState(
                runtime = baseRuntime,
                settings = settings,
                navState = SharedNavState(overlay = RelaisOverlayDestination.Settings(SharedSettingsSubRoute.BACKUP)),
            ),
        )
        renderComposable(File(outDir, "desktop_04f_telemetry_sensors.png"), 1280, 800) {
            RelaisSharedTheme {
                SharedTelemetryDialog(
                    overview = SharedTelemetryOverview(
                        contactDestHash = peerDest,
                        contactName = "Alice",
                        overview = ContactTelemetryOverview(
                            latestReading = ContactTelemetryReading(
                                timestampMs = System.currentTimeMillis(),
                                isLive = true,
                                extras = ContactTelemetryExtras(
                                    batteryPercent = 82,
                                    batteryCharging = true,
                                    temperatureC = 21.5,
                                    humidityPct = 48.0,
                                    rssiDbm = -68.0,
                                    cpuLoadPct = 14.0,
                                    information = "Sensor gateway online",
                                ),
                            ),
                        ),
                    ),
                    tileLoader = { _, _, _ -> null },
                    onRefreshTelemetry = {},
                    onOpenExternalMap = { _, _ -> },
                    onDismiss = {},
                )
            }
        }
        renderSnapshot(
            File(outDir, "desktop_05_qr.png"),
            DesktopUiState(
                runtime = baseRuntime,
                settings = settings,
                navState = SharedNavState(overlay = RelaisOverlayDestination.Qr(0)),
            ),
        )
        renderSnapshot(
            File(outDir, "desktop_06_4pane_dark.png"),
            DesktopUiState(
                runtime = baseRuntime,
                settings = settings.copy(themeModeCode = SharedThemeMode.DARK.code),
                chats = chats,
                trustedContacts = listOf(peer),
                activeMessages = listOf(msg1, msg2),
                navState = SharedNavState(
                    selectedTab = SharedMainTab.MESSAGES,
                    activeConversation = SharedActiveConversation(peerDest, false),
                    overlay = RelaisOverlayDestination.ContactProfile(peerDest),
                ),
            ),
        )
        val groupChat = SharedConversationItem(
            "33".repeat(16), "Family", true,
            msg1.copy(messageHash = "m3", conversationId = "33".repeat(16), isGroup = true, body = "See you on the local mesh tonight"),
            unreadCount = 2, sortTimestampMs = msg1.timestampMs,
        )
        renderComposable(File(outDir, "mobile_01_chats_dark.png"), 412, 892) {
            RelaisSharedTheme(themeMode = SharedThemeMode.DARK) {
                SharedChatsListPane(
                    items = chats + groupChat,
                    connectivityBadge = SharedConnectivityBadge.CONNECTED,
                    pendingRequestsCount = 0,
                    pendingGroupInvites = emptyList(),
                    archivedCount = 0,
                    archivedUnreadCount = 0,
                    selectedConversationId = null,
                    onOpenSearch = {}, onNewChat = {}, onOpenConversation = { _, _ -> },
                    onTogglePin = {}, onToggleMute = {}, onToggleArchive = {},
                    onDeleteConversation = {}, onOpenArchived = {}, onOpenRequests = {},
                    onAcceptGroupInvite = {}, onDeclineGroupInvite = {},
                )
            }
        }
        renderComposable(File(outDir, "mobile_02_conversation_light.png"), 412, 892) {
            RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT) {
                SharedConversationPane(
                    conversationId = peerDest, title = "Alice", isGroup = false, isSelfNote = false,
                    routeSummary = "Internet · 1 hop", isSharingLiveLocation = false,
                    messages = listOf(msg1, msg2), senderNameResolver = { "Alice" }, typingSummary = null,
                    playingMessageHash = null, isRecordingVoice = false, imageLoader = { null },
                    onStartCall = {}, onOpenInfo = {}, onSendText = { _, _ -> }, onTypingChanged = {},
                    onAttachFile = {}, onToggleVoiceRecord = {}, onToggleVoicePlay = {},
                    onOpenImage = {}, onOpenAttachment = {}, onSaveAttachment = {},
                    onOpenLocation = {}, onAddSharedContact = {}, onReact = { _, _ -> },
                    onCopyText = {}, onDeleteMessage = {},
                )
            }
        }

        outDir.listFiles().orEmpty().forEach { f ->
            assertTrue("Rendered screenshot missing or empty: ${f.name}", f.isFile && f.length() > 10_000L)
        }
    }

    @Test
    fun controllerRefreshPopulatesActivePeerRouteForDirectConversationAndSkipsGroupsOrSelf() {
        val idDao: fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao = org.koin.java.KoinJavaComponent.getKoin().get()
        val peerHex = "33".repeat(16)
        idDao.upsertAnnounce(
            fr.sakemaer.relais.shared.core.SharedAnnounce(
                destHash = peerHex,
                identityHash = "44".repeat(16),
                publicKeyHex = "55".repeat(64),
                displayName = "Peer",
                aspect = "lxmf.delivery",
                hops = 2,
                viaInterface = "tcp_hub",
                lastSeenMs = System.currentTimeMillis(),
            ),
        )
        controller.openConversation(peerHex, isGroup = false)
        controller.refresh()
        assertEquals(
            fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo(
                fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind.INTERNET,
                2,
            ),
            controller.state.value.activePeerRoute,
        )

        controller.openConversation(fr.sakemaer.relais.shared.core.SharedConstants.SELF_NOTE_ID, isGroup = false)
        controller.refresh()
        assertEquals(null, controller.state.value.activePeerRoute)

        controller.openConversation(peerHex, isGroup = true)
        controller.refresh()
        assertEquals(null, controller.state.value.activePeerRoute)
    }

    private fun renderSnapshot(outFile: File, state: DesktopUiState) =
        renderComposable(outFile, 1280, 800) {
            DesktopRootContent(state = state, controller = controller)
        }

    private fun renderComposable(outFile: File, width: Int, height: Int, content: @androidx.compose.runtime.Composable () -> Unit) {
        @Suppress("OPT_IN_USAGE")
        val scene = ImageComposeScene(width = width, height = height) { content() }
        scene.use {
            val img = it.render()
            val data = img.encodeToData(EncodedImageFormat.PNG)!!
            outFile.writeBytes(data.bytes)
        }
    }
}
