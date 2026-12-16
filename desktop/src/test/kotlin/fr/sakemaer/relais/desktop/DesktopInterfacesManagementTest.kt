package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.engine.DesktopInterfacesManager
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.HdlcFramer
import fr.sakemaer.relais.reticulum.interfaces.RnsIfacCodec
import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import fr.sakemaer.relais.reticulum.rns.RnsStampConfig
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.ui.screens.SharedInterfacesPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalTestApi::class)
class DesktopInterfacesManagementTest {

    @Test
    fun daoEditPreservesDisabledStateAndManagerDiffReloadConnectsWithIfac() = runBlocking {
        val tmp = Files.createTempDirectory("relais-iface-mgr").toFile()
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tmp.path, osName = "Linux")
        val db = DesktopDatabase(dirs)
        val vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
        val dao = DesktopIdentityNetworkDao(db, vault)

        val serverA = ServerSocket(0)
        val serverB = ServerSocket(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val id = RnsIdentity.generate()
        val transport = RnsTransport(scope = scope, stampConfig = RnsStampConfig.DISABLED, localTransportIdHash = id.identityHash)
        val statusHits = AtomicInteger(0)
        val manager = DesktopInterfacesManager(
            identityDao = dao,
            onLanPeerDiscovered = {},
            onTcpConnected = {},
            onStatusChanged = { statusHits.incrementAndGet() },
        )

        val codecA = RnsIfacCodec.fromCredentials("MESH_A", "pass-a")!!
        val acceptA = launch(Dispatchers.IO) {
            while (true) {
                val s = runCatching { serverA.accept() }.getOrNull() ?: break
                launch(Dispatchers.IO) {
                    s.use { sock ->
                        val dec = HdlcFramer.StreamDecoder(32_768 + codecA.ifacSize)
                        val buf = ByteArray(4096)
                        while (true) {
                            val n = runCatching { sock.getInputStream().read(buf) }.getOrDefault(-1)
                            if (n <= 0) break
                            dec.feed(buf, 0, n)
                        }
                    }
                }
            }
        }
        val acceptB = launch(Dispatchers.IO) {
            while (true) {
                val s = runCatching { serverB.accept() }.getOrNull() ?: break
                launch(Dispatchers.IO) {
                    s.use { sock ->
                        val buf = ByteArray(1024)
                        while (runCatching { sock.getInputStream().read(buf) }.getOrDefault(-1) > 0) Unit
                    }
                }
            }
        }

        try {
            // Leave only custom servers enabled for deterministic local test
            dao.getInterfaces().forEach { dao.setInterfaceEnabled(it.id, false) }
            dao.upsertTcpInterface("tcp_stay", "Stay Hub", " 127.0.0.1 ", serverB.localPort, "", "")
            dao.upsertTcpInterface("tcp_ifac", "Edit Me", "127.0.0.1", serverA.localPort, "MESH_A", "wrong-pass")
            dao.setInterfaceEnabled("tcp_ifac", false)
            // Editing a disabled server must preserve enabled = false
            dao.upsertTcpInterface("tcp_ifac", "Ifac Hub", " 127.0.0.1 ", serverA.localPort, " MESH_A ", " pass-a ")
            val editedCfg = dao.getInterfaces().first { it.id == "tcp_ifac" }
            assertFalse("Editing disabled server must preserve enabled=false", editedCfg.enabled)
            assertEquals("Ifac Hub", editedCfg.name)
            assertEquals("MESH_A", editedCfg.ifacNetName)
            assertEquals("pass-a", editedCfg.ifacPassphrase)

            // Start Stay Hub first
            manager.reloadInterfaces(transport, scope, enableNetworkSockets = true)
            withTimeout(5_000) {
                while (manager.onlineInterfaceSummaries().none { it.id == "tcp_stay" && it.isOnline }) delay(20)
            }
            val stayBefore = transport.getRegisteredInterfaces().first { it.id == "tcp_stay" }

            // Enable tcp_ifac and trigger diff reload: tcp_stay instance must remain untouched!
            dao.setInterfaceEnabled("tcp_ifac", true)
            manager.reloadInterfaces(transport, scope, enableNetworkSockets = true)
            withTimeout(5_000) {
                while (manager.onlineInterfaceSummaries().none { it.id == "tcp_ifac" && it.isOnline }) delay(20)
            }
            val stayAfter = transport.getRegisteredInterfaces().first { it.id == "tcp_stay" }
            assertTrue("Untouched TCP interface must not be torn down on diff reload", stayBefore === stayAfter)
            assertTrue(statusHits.get() >= 2)
            val ifacSummary = manager.onlineInterfaceSummaries().first { it.id == "tcp_ifac" }
            assertTrue(ifacSummary.isOnline)
            assertEquals(null, ifacSummary.statusWarning)
        } finally {
            runBlocking { manager.stopAll(transport) }
            acceptA.cancel()
            acceptB.cancel()
            runCatching { transport.shutdown() }
            scope.cancel()
            runCatching { serverA.close() }
            runCatching { serverB.close() }
            runCatching { db.close() }
            tmp.deleteRecursively()
        }
    }

    @Test
    fun sharedInterfacesPaneRendersStatusSupportsEditingAndShowsPresets() {
        var saved: List<Any?>? = null
        val rows = listOf(
            SharedInterfaceConfig(
                id = "auto_lan",
                type = "AUTO_LAN",
                name = "LAN AutoInterface",
                enabled = true,
                isOnline = true,
                rxBytes = 1024L,
                txBytes = 2048L,
            ),
            SharedInterfaceConfig(
                id = "tcp_custom_1",
                type = "TCP_CLIENT",
                name = "My Private IFAC",
                enabled = true,
                host = "mesh.example.org",
                port = 4242,
                ifacNetName = "",
                ifacPassphrase = "secret-only",
                isOnline = true,
                statusWarning = TcpClientInterface.WARNING_IFAC_MISMATCH,
            ),
            SharedInterfaceConfig(
                id = "tcp_connecting",
                type = "TCP_CLIENT",
                name = "Pending Relay",
                enabled = true,
                host = "pending.example.org",
                port = 4965,
                isOnline = false,
            ),
        )

        DesktopComposeUiTest(width = 960, height = 1400, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedInterfacesPane(
                            interfaces = rows,
                            onBack = {},
                            onToggleInterface = { _, _ -> },
                            onSaveTcpInterface = { id, name, host, port, ifacNet, ifacPass ->
                                saved = listOf(id, name, host, port, ifacNet, ifacPass)
                            },
                            onDeleteInterface = {},
                        )
                    }
                }
            }

            onNodeWithText("My Private IFAC").assertIsDisplayed()
            onNodeWithText("mesh.example.org:4242 · IFAC · Online · ↑0 B ↓0 B · ⚠ IFAC mismatch — check credentials").assertIsDisplayed()
            onNodeWithText("pending.example.org:4965 · Connecting…").assertIsDisplayed()
            onNodeWithText("Community TCP presets").assertIsDisplayed()

            onAllNodesWithText("Add").onFirst().performScrollTo().performClick()
            waitForIdle()
            assertEquals("tcp_preset_sideband", saved?.get(0))

            // Open Edit dialog on first TCP row (My Private IFAC)
            saved = null
            onAllNodesWithContentDescription("Edit TCP server").onFirst().performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("Edit TCP server").assertIsDisplayed()
            val fields = onAllNodes(hasSetTextAction())
            fields[0].performTextReplacement("Updated Relay")
            fields[1].performTextReplacement("relay2.example.org")
            fields[3].performTextReplacement("NEW_MESH")
            onNodeWithText("Save").performClick()
            waitForIdle()

            assertEquals("tcp_custom_1", saved?.get(0))
            assertEquals("Updated Relay", saved?.get(1))
            assertEquals("relay2.example.org", saved?.get(2))
            assertEquals(4242, saved?.get(3))
            assertEquals("NEW_MESH", saved?.get(4))
            assertEquals("secret-only", saved?.get(5))
        }
    }
}
