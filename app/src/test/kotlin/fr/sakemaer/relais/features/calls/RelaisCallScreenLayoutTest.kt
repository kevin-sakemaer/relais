package fr.sakemaer.relais.features.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelaisCallScreenLayoutTest {

    @Test
    fun activeAndIncomingCallButtonsUseEqualWeightCenteredColumns() {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !File(dir, "app/src/main/kotlin/fr/sakemaer/relais/features/calls/presentation/RelaisCallScreen.kt").isFile) {
            dir = dir.parentFile
        }
        val src = File(dir!!, "app/src/main/kotlin/fr/sakemaer/relais/features/calls/presentation/RelaisCallScreen.kt").readText()

        val activeRowBlock = src.substringAfter("CallToggleTile(").substringBefore("onClick = onHangup")
        assertEquals(
            "All 5 active-call toggle tiles must use Modifier.weight(1f)",
            5,
            Regex(Regex.escape("modifier = Modifier.weight(1f)")).findAll(activeRowBlock).count(),
        )
        assertTrue(src.contains("private fun CallToggleTile(") && src.contains("modifier: Modifier = Modifier"))
        assertTrue(src.contains("textAlign = TextAlign.Center") && src.contains("maxLines = 2"))

        val incomingBlock = src.substringAfter("CallState.INCOMING_RINGING) {").substringBefore("} else {")
        assertEquals(
            "All 3 incoming call action columns must use Modifier.weight(1f)",
            3,
            Regex(Regex.escape("Modifier.weight(1f)")).findAll(incomingBlock).count(),
        )
        assertEquals(
            "All 3 incoming call buttons must share uniform 68.dp diameter",
            3,
            Regex(Regex.escape("Modifier.size(68.dp)")).findAll(incomingBlock).count(),
        )
        assertFalse(incomingBlock.contains("Modifier.size(72.dp)"))
    }
}
