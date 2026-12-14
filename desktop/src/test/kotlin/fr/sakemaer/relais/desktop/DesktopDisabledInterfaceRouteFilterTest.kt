package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.engine.DesktopRouteTracker
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.shared.core.SharedAnnounce
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesktopDisabledInterfaceRouteFilterTest {

    private lateinit var tempDir: File
    private lateinit var db: DesktopDatabase
    private lateinit var dao: DesktopIdentityNetworkDao

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais_disabled_route").toFile()
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempDir.path, osName = "Linux")
        val secrets = DesktopSecretStore(dirs, useOsBackend = false)
        val vault = DesktopVault(dirs, secrets)
        db = DesktopDatabase(dirs)
        dao = DesktopIdentityNetworkDao(db, vault)
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun disabledConfiguredInterfaceRouteIsFilteredWhileActiveInterfaceIsReturned() {
        dao.upsertTcpInterface("tcp_disabled", "Old Relay", "127.0.0.1", 4242, "", "")
        dao.setInterfaceEnabled("tcp_disabled", false)
        dao.upsertTcpInterface("tcp_active", "SAKEMARE", "127.0.0.1", 4243, "", "")

        val disabledPeer = "11".repeat(16)
        val activePeer = "22".repeat(16)
        dao.upsertAnnounce(SharedAnnounce(disabledPeer, "aa".repeat(16), "bb".repeat(64), "Disabled", "lxmf.delivery", 2, "tcp_disabled", 1_000L))
        dao.upsertAnnounce(SharedAnnounce(activePeer, "cc".repeat(16), "dd".repeat(64), "Active", "lxmf.delivery", 2, "tcp_active", 2_000L))

        val tracker = DesktopRouteTracker()
        assertNull(tracker.resolvePeerRoute(disabledPeer, null, dao))
        assertNotNull(tracker.resolvePeerRoute(activePeer, null, dao))
    }
}
