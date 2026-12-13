package fr.sakemaer.relais.reticulum.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrMatrixCodecTest {

    @Test
    fun encodeMatrixGeneratesNonEmptyMatrixAndRejectsBlankPayload() {
        assertNull(QrMatrixCodec.encodeMatrix(""))
        assertNull(QrMatrixCodec.encodeMatrix("   "))

        val m1 = QrMatrixCodec.encodeMatrix("lxma://0123456789abcdef0123456789abcdef?name=Alice", 200)
        assertNotNull(m1)
        assertTrue(m1!!.width >= 200 && m1.height >= 200)

        var darkCount = 0
        for (y in 0 until m1.height) {
            for (x in 0 until m1.width) {
                if (m1.get(x, y)) darkCount++
            }
        }
        assertTrue("Expected both dark and light modules", darkCount in 1 until (m1.width * m1.height))

        val m2 = QrMatrixCodec.encodeMatrix("lxma://0123456789abcdef0123456789abcdef?name=Alice", 200)
        assertEquals(m1, m2)
        assertEquals(m1.hashCode(), m2.hashCode())
    }
}
