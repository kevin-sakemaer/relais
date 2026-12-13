package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.rns.PathTable
import fr.sakemaer.relais.reticulum.rns.RnsResourceConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RnsResourcePythonInteropLimitsTest {

    @Test
    fun maxSegmentBytesMatchesPythonRnsMaxEfficientSize() {
        val pythonMaxEfficientSize = 1 * 1024 * 1024 - 1
        assertEquals(pythonMaxEfficientSize, RnsResourceConstants.MAX_SEGMENT_BYTES)
        assertTrue(RnsResourceConstants.MAX_SEGMENT_BYTES <= 3 * pythonMaxEfficientSize)
        assertTrue(RnsResourceConstants.MAX_SPLIT_TOTAL_BYTES >= 128 * 1024 * 1024)
    }

    @Test
    fun pathTableCachesAndClearsPropagationTransferLimits() {
        val table = PathTable()
        val destHash = ByteArray(16) { (it + 1).toByte() }

        assertNull(table.recallPropagationTransferLimitKb(destHash))
        table.rememberPropagationTransferLimitKb(destHash, 0)
        assertNull(table.recallPropagationTransferLimitKb(destHash))

        table.rememberPropagationTransferLimitKb(destHash, 153_600)
        assertEquals(153_600, table.recallPropagationTransferLimitKb(destHash))

        table.clear()
        assertNull(table.recallPropagationTransferLimitKb(destHash))
    }
}
