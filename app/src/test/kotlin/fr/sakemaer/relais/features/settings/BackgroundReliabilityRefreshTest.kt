package fr.sakemaer.relais.features.settings

import fr.sakemaer.relais.features.settings.presentation.shouldPollBatteryStatusAfterFocusReturn
import fr.sakemaer.relais.features.settings.presentation.shouldPollPermissionStatusAfterFocusReturn
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BackgroundReliabilityRefreshTest {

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
    fun batteryOptimizationCardRefreshesOnResumeAndWindowFocus() {
        val screenFile = File(
            findRepoRoot(),
            "app/src/main/kotlin/fr/sakemaer/relais/features/settings/presentation/BackgroundReliabilityScreen.kt",
        )
        assertTrue("Missing BackgroundReliabilityScreen.kt", screenFile.isFile)
        val source = screenFile.readText()
        assertTrue("Must store battery optimization state in Compose state", source.contains("mutableStateOf("))
        assertTrue("Must observe Lifecycle.Event.ON_RESUME", source.contains("ON_RESUME") && source.contains("LifecycleEventObserver"))
        assertTrue("Must observe window focus changes via LocalWindowInfo", source.contains("LocalWindowInfo"))
    }

    @Test
    fun delayedFollowUpCheckRunsOnlyWhenFocusedAndNotYetIgnoring() {
        assertTrue(shouldPollBatteryStatusAfterFocusReturn(isWindowFocused = true, ignoringBatteryOpt = false))
        assertFalse(shouldPollBatteryStatusAfterFocusReturn(isWindowFocused = true, ignoringBatteryOpt = true))
        assertFalse(shouldPollBatteryStatusAfterFocusReturn(isWindowFocused = false, ignoringBatteryOpt = false))
        assertFalse(shouldPollBatteryStatusAfterFocusReturn(isWindowFocused = false, ignoringBatteryOpt = true))
    }

    @Test
    fun fullScreenIncomingCallPermissionsAndActivityHardeningAreWired() {
        assertTrue(shouldPollPermissionStatusAfterFocusReturn(isWindowFocused = true, allGranted = false))
        assertFalse(shouldPollPermissionStatusAfterFocusReturn(isWindowFocused = true, allGranted = true))
        assertFalse(shouldPollPermissionStatusAfterFocusReturn(isWindowFocused = false, allGranted = false))
        assertFalse(shouldPollPermissionStatusAfterFocusReturn(isWindowFocused = false, allGranted = true))

        val repoRoot = findRepoRoot()
        val manifest = File(repoRoot, "app/src/main/AndroidManifest.xml").readText()
        val callActivity = File(
            repoRoot,
            "app/src/main/kotlin/fr/sakemaer/relais/features/calls/presentation/RelaisCallActivity.kt",
        ).readText()
        val bgScreen = File(
            repoRoot,
            "app/src/main/kotlin/fr/sakemaer/relais/features/settings/presentation/BackgroundReliabilityScreen.kt",
        ).readText()
        val pickerHelper = File(
            repoRoot,
            "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisMediaPickerHelper.kt",
        ).readText()
        val enStrings = File(repoRoot, "app/src/main/res/values/strings.xml").readText()
        val frStrings = File(repoRoot, "app/src/main/res/values-fr/strings.xml").readText()

        assertTrue(manifest.contains("android.permission.USE_FULL_SCREEN_INTENT"))
        assertTrue(manifest.contains("android.permission.SYSTEM_ALERT_WINDOW"))
        assertTrue(manifest.contains("android:showWhenLocked=\"true\""))
        assertTrue(manifest.contains("android:turnScreenOn=\"true\""))

        assertTrue(callActivity.contains("setShowWhenLocked(true)"))
        assertTrue(callActivity.contains("setTurnScreenOn(true)"))
        assertTrue(callActivity.contains("FLAG_KEEP_SCREEN_ON"))
        assertTrue(callActivity.contains("requestDismissKeyguard"))

        assertTrue(bgScreen.contains("canUseFullScreenIntent"))
        assertTrue(bgScreen.contains("Settings.canDrawOverlays"))
        assertTrue(bgScreen.contains("onOpenFullScreenCallSettings"))
        assertTrue(bgScreen.contains("onOpenOverlayCallSettings"))

        assertTrue(pickerHelper.contains("ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT"))
        assertTrue(pickerHelper.contains("ACTION_MANAGE_OVERLAY_PERMISSION"))

        for (key in listOf(
            "bg_fullscreen_calls_ok",
            "bg_fullscreen_calls_needed",
            "bg_overlay_calls_ok",
            "bg_overlay_calls_needed",
        )) {
            assertTrue("EN missing $key", enStrings.contains("name=\"$key\""))
            assertTrue("FR missing $key", frStrings.contains("name=\"$key\""))
        }
    }
}
