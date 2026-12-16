package fr.sakemaer.relais.features.messaging

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PropagationSelectorReliabilityTest {

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(5) {
            if (dir != null && File(dir, "relais-shared").isDirectory) return dir!!
            dir = dir?.parentFile
        }
        error("Could not locate repository root")
    }

    @Test
    fun androidPropagationSelectorUsesDedicatedAspectQueryAndGatedBackupNodes() {
        val root = resolveRepoRoot()
        val daoSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/db/NetworkAndCallsDao.kt").readText()
        val selectorSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisPropagationNodeSelector.kt").readText()

        assertTrue(daoSrc.contains("fun listAnnouncesByAspect("))
        assertTrue(daoSrc.contains("WHERE aspect = ?"))

        assertTrue(selectorSrc.contains("""networkDao.listAnnouncesByAspect("lxmf.propagation""""))
        assertTrue(selectorSrc.contains("networkDao.findAnnounce(chosen)"))
        assertTrue(selectorSrc.contains("PropagationNodeSelectionPolicy.shouldUseBackupNodes("))
        assertFalse(selectorSrc.contains("""networkDao.listAnnounces(200).filter { it.aspect == "lxmf.propagation" }"""))
    }
}
