package fr.sakemaer.relais.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density

/**
 * Runs a Desktop Compose UI test in a generous default viewport so fallback CI fonts do not
 * clip scrollable rows before assertions or clicks run.
 */
@OptIn(ExperimentalTestApi::class)
fun runDesktopUiTest(
    width: Int = 960,
    height: Int = 1400,
    density: Density = Density(2f),
    block: ComposeUiTest.() -> Unit,
) {
    DesktopComposeUiTest(width = width, height = height, density = density).runTest {
        block()
    }
}

/**
 * Scrolls [node] into view when inside a scrollable container, clicks it, and waits for idle.
 */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.scrollAndClick(node: SemanticsNodeInteraction) {
    runCatching { node.performScrollTo() }
    node.performClick()
    waitForIdle()
}
