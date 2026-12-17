package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DesktopComposeTestHelpersTest {

    @Test
    fun scrollAndClickClicksOffscreenScrollableItemAndNonScrollableHeaderButton() {
        var headerClicks = 0
        var bottomClicks = 0

        runDesktopUiTest(width = 640, height = 400, density = Density(2f)) {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Button(onClick = { headerClicks++ }) {
                                Text("Header Action")
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                Spacer(modifier = Modifier.height(600.dp))
                                Button(
                                    onClick = { bottomClicks++ },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Bottom Clipped Action")
                                }
                            }
                        }
                    }
                }
            }
            waitForIdle()

            scrollAndClick(onNodeWithText("Header Action"))
            scrollAndClick(onNodeWithText("Bottom Clipped Action"))

            assertEquals(1, headerClicks)
            assertEquals(1, bottomClicks)
        }
    }
}
