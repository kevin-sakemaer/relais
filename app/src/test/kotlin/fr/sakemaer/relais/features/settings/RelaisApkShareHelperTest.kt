package fr.sakemaer.relais.features.settings

import fr.sakemaer.relais.features.settings.data.buildExportApkFileName
import fr.sakemaer.relais.features.settings.data.copyApkIfNeeded
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RelaisApkShareHelperTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun buildExportApkFileNameSanitizesVersionAndHandlesBlank() {
        assertEquals("Relais-1.0.0.apk", buildExportApkFileName("1.0.0"))
        assertEquals("Relais-1.2-beta-rc.apk", buildExportApkFileName(" 1.2 beta/rc "))
        assertEquals("Relais.apk", buildExportApkFileName(null))
        assertEquals("Relais.apk", buildExportApkFileName("   "))
    }

    @Test
    fun copyApkIfNeededCopiesReusesRefreshesAndCleansOldExports() {
        val sourceApk = tempFolder.newFile("base.apk")
        val v1Bytes = "relais-apk-v1".toByteArray()
        sourceApk.writeBytes(v1Bytes)
        sourceApk.setLastModified(1_000_000L)

        val exportDir = File(tempFolder.root, "relais_export").apply { mkdirs() }
        val staleOld = File(exportDir, "Relais-0.9.0.apk").apply { writeText("old") }
        val unrelated = File(exportDir, "cam_123.jpg").apply { writeText("keep") }

        val first = copyApkIfNeeded(sourceApk, exportDir, "Relais-1.0.0.apk")
        assertNotNull(first)
        assertArrayEquals(v1Bytes, first!!.readBytes())
        assertFalse("Stale Relais-*.apk must be deleted", staleOld.exists())
        assertTrue("Unrelated export cache files stay intact", unrelated.exists())

        // Sentinel modification inside cached copy stays untouched if source matches length & mtime
        first.writeBytes("cached-hit-00".toByteArray())
        first.setLastModified(1_000_000L)
        val cached = copyApkIfNeeded(sourceApk, exportDir, "Relais-1.0.0.apk")
        assertEquals("cached-hit-00", cached!!.readText())

        // Source APK updated -> triggers refresh
        val v2Bytes = "relais-apk-v2-updated".toByteArray()
        sourceApk.writeBytes(v2Bytes)
        sourceApk.setLastModified(2_000_000L)
        val refreshed = copyApkIfNeeded(sourceApk, exportDir, "Relais-1.0.0.apk")
        assertArrayEquals(v2Bytes, refreshed!!.readBytes())
        assertNull(copyApkIfNeeded(File(tempFolder.root, "missing.apk"), exportDir, "Relais-1.0.0.apk"))
    }
}
