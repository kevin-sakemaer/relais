package fr.sakemaer.relais.reticulum.rns

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PeerLinkMetricsStoreTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun recordsQueriesExpiresAndClearsLinkMetrics() {
        var nowMs = 1_000_000L
        val store = PeerLinkMetricsStore(clockMs = { nowMs })
        val events = ArrayList<Pair<String, PeerLinkMetricsStore.Metric>>()
        store.onRecorded = { hex, m -> events += hex to m }

        store.record(ByteArray(0), 231, 2000L)
        store.recordHex("   ", 231, 2000L)
        assertTrue(events.isEmpty())

        val dest = ByteArray(16) { (it + 1).toByte() }
        store.record(dest, negotiatedMtu = 231, rttMs = 2_450L)
        assertEquals(1, events.size)

        val hex = events[0].first
        val queried = store.get(hex.uppercase())
        assertNotNull(queried)
        assertEquals(500, queried!!.negotiatedMtu) // clamped to >= RnsConstants.MTU (500)
        assertEquals(2_450L, queried.rttMs)

        nowMs += 30L * 60_000L + 1L
        assertNull(store.get(hex))

        store.recordHex(hex, negotiatedMtu = 262_144, rttMs = -5L)
        val clamped = store.get(hex)!!
        assertEquals(262_144, clamped.negotiatedMtu)
        assertEquals(0L, clamped.rttMs)

        store.clear()
        assertNull(store.get(hex))
    }

    @Test
    fun handshakeCoordinatorRecordsInitiatorProofMetricsWithoutChangingWireFormat() {
        val root = findRepoRoot()
        val coordSrc = File(
            root,
            "reticulum-core/src/main/kotlin/fr/sakemaer/relais/reticulum/rns/RnsLinkHandshakeCoordinator.kt",
        ).readText()
        assertTrue(coordSrc.contains("link.transport.linkMetrics.record("))
        assertTrue(coordSrc.contains("RnsLinkWireCodec.buildLinkRequestPayload"))
    }
}
