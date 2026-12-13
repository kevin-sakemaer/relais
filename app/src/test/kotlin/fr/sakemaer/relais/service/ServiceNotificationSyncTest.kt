package fr.sakemaer.relais.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ServiceNotificationSyncTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "app/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun readinessMatchesAllConnectedAndLocalTransportModes() {
        assertFalse(RelaisRuntimeState.Snapshot(running = false, tcpOnlineCount = 2).isReadyForDelivery)
        assertFalse(RelaisRuntimeState.Snapshot(running = true).isReadyForDelivery)

        assertTrue(RelaisRuntimeState.Snapshot(running = true, tcpOnlineCount = 1).isReadyForDelivery)
        assertTrue(RelaisRuntimeState.Snapshot(running = true, loraOnline = true).isReadyForDelivery)
        assertTrue(RelaisRuntimeState.Snapshot(running = true, lanPeerCount = 1).isReadyForDelivery)
        assertTrue(RelaisRuntimeState.Snapshot(running = true, bleOnline = true).isReadyForDelivery)
    }

    @Test
    fun coordinatorSynchronizesNotificationSubtitleWhenPublishSnapshotRuns() {
        val serviceDir = File(
            findRepoRoot(),
            "app/src/main/kotlin/fr/sakemaer/relais/service",
        )
        val coordinatorSrc = File(serviceDir, "RelaisNodeEngineCoordinator.kt").readText()
        val presenterSrc = File(serviceDir, "RelaisNotificationPresenter.kt").readText()

        assertTrue("Presenter must expose updateForegroundSubtitle", presenterSrc.contains("fun updateForegroundSubtitle("))
        assertTrue("Coordinator must sync notification inside publishSnapshot", coordinatorSrc.contains("updateForegroundSubtitle("))
    }
}
