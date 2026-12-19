package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.shared.core.RelaisBuildVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NodeMaintenanceAndDeliveryTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun outboundRetryBackoffScalesFrom10sTo2MinMax() {
        assertEquals(10_000L, NodeMaintenancePolicy.outboundRetryBackoffMs(-1))
        assertEquals(10_000L, NodeMaintenancePolicy.outboundRetryBackoffMs(0))
        assertEquals(20_000L, NodeMaintenancePolicy.outboundRetryBackoffMs(1))
        assertEquals(40_000L, NodeMaintenancePolicy.outboundRetryBackoffMs(2))
        assertEquals(80_000L, NodeMaintenancePolicy.outboundRetryBackoffMs(3))
        assertEquals(120_000L, NodeMaintenancePolicy.outboundRetryBackoffMs(4))
        assertEquals(120_000L, NodeMaintenancePolicy.outboundRetryBackoffMs(10))
    }

    @Test
    fun propagationSyncReannounceAndReconnectDebounceRespectIntervals() {
        assertTrue(NodeMaintenancePolicy.shouldSyncPropagation(1_000L, 0L, isForegroundUi = true))
        assertFalse(NodeMaintenancePolicy.shouldSyncPropagation(25_000L, 1_000L, isForegroundUi = true))
        assertTrue(NodeMaintenancePolicy.shouldSyncPropagation(31_000L, 1_000L, isForegroundUi = true))
        assertFalse(NodeMaintenancePolicy.shouldSyncPropagation(90_000L, 1_000L, isForegroundUi = false))
        assertTrue(NodeMaintenancePolicy.shouldSyncPropagation(121_000L, 1_000L, isForegroundUi = false))

        assertTrue(NodeMaintenancePolicy.shouldPeriodicReannounce(1_000L, 0L))
        assertFalse(NodeMaintenancePolicy.shouldPeriodicReannounce(3_800_000L, 1_000L))
        assertTrue(NodeMaintenancePolicy.shouldPeriodicReannounce(3_901_000L, 1_000L))

        assertTrue(NodeMaintenancePolicy.shouldTriggerReconnectRefresh(500L, 0L))
        assertFalse(NodeMaintenancePolicy.shouldTriggerReconnectRefresh(2_500L, 500L))
        assertTrue(NodeMaintenancePolicy.shouldTriggerReconnectRefresh(3_500L, 500L))
    }

    @Test
    fun backupPropagationSelectorExcludesPrimaryAndSortsByHops() {
        val p1 = "a".repeat(32)
        val b1 = "b".repeat(32)
        val b2 = "c".repeat(32)
        val b3 = "d".repeat(32)

        val picked = NodeMaintenancePolicy.selectBackupPropagationHexes(
            primaryHex = "  ${p1.uppercase()}  ",
            candidates = listOf(
                p1 to 1,
                "too_short" to 1,
                b2.uppercase() to 3,
                b1 to 2,
                b1.uppercase() to 4,
                b3 to 5,
            ),
        )
        assertEquals(listOf(b1, b2), picked)

        val pickedNoPrimary = NodeMaintenancePolicy.selectBackupPropagationHexes(
            primaryHex = null,
            candidates = listOf(b2 to 2, b1 to 1),
            maxBackups = 1,
        )
        assertEquals(listOf(b1), pickedNoPrimary)
        assertTrue(NodeMaintenancePolicy.selectBackupPropagationHexes(null, listOf(b1 to 1), maxBackups = -2).isEmpty())
    }

    @Test
    fun reactionSpacingServiceHardeningAndVersion020WiringInvariants() {
        val root = findRepoRoot()
        val bubble = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageBubble.kt").readText()
        val engine = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisNodeEngineCoordinator.kt").readText()
        val service = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisNodeService.kt").readText()
        val gradle = File(root, "app/build.gradle.kts").readText()
        val versionProps = File(root, "version.properties").readText()

        assertTrue(bubble.contains(".offset(y = (-6).dp)"))
        assertTrue(bubble.contains(".clickable(enabled = canToggle) { onToggleReaction(message.messageHash, emoji, mine) }"))
        assertFalse(bubble.contains("onClick = { onToggleReaction"))

        assertTrue(engine.contains("backupPropagationNodesProvider ="))
        assertTrue(engine.contains("driversManager.onTcpConnected ="))
        assertTrue(engine.contains("NodeMaintenancePolicy.shouldSyncPropagation("))
        assertTrue(engine.contains("syncWithAutoFailover("))
        val selectorSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisPropagationNodeSelector.kt").readText()
        assertTrue(selectorSrc.contains("PropagationNodeSelectionPolicy"))

        assertTrue(service.contains("networkSwitched"))
        assertTrue(service.contains("onConnectivityLost()"))

        assertTrue(gradle.contains("version.properties"))
        assertTrue(RelaisBuildVersion.VERSION_CODE >= 73)
        assertTrue(Regex("""^\d+\.\d+\.\d+$""").matches(RelaisBuildVersion.VERSION_NAME))
        assertTrue(versionProps.contains("versionCode=${RelaisBuildVersion.VERSION_CODE}"))
        assertTrue(versionProps.contains("versionName=${RelaisBuildVersion.VERSION_NAME}"))
    }
}
