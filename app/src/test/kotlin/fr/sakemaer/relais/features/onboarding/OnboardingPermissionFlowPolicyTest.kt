package fr.sakemaer.relais.features.onboarding

import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionFlowPolicy
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionSnapshot
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OnboardingPermissionFlowPolicyTest {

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

    private fun snapshot(
        sdkInt: Int = 35,
        notifications: Boolean = false,
        mic: Boolean = false,
        camera: Boolean = false,
        bluetooth: Boolean = false,
        location: Boolean = false,
        bgLocation: Boolean = false,
        battery: Boolean = false,
        fullScreen: Boolean = false,
        overlay: Boolean = false,
    ) = OnboardingPermissionSnapshot(
        sdkInt = sdkInt,
        notificationsGranted = notifications,
        microphoneGranted = mic,
        cameraGranted = camera,
        bluetoothGranted = bluetooth,
        locationGranted = location,
        backgroundLocationGranted = bgLocation,
        batteryOptimizationIgnored = battery,
        fullScreenCallsGranted = fullScreen,
        callOverlayGranted = overlay,
    )

    @Test
    fun apiLevelFilteringMatchesAndroidSdkRequirements() {
        val api26 = OnboardingPermissionFlowPolicy.pendingSteps(snapshot(sdkInt = 26))
        assertEquals(
            listOf(
                OnboardingPermissionStep.MICROPHONE,
                OnboardingPermissionStep.CAMERA,
                OnboardingPermissionStep.LOCATION,
                OnboardingPermissionStep.BATTERY_OPTIMIZATION,
                OnboardingPermissionStep.CALL_OVERLAY,
            ),
            api26,
        )

        val api31 = OnboardingPermissionFlowPolicy.pendingSteps(snapshot(sdkInt = 31))
        assertTrue(OnboardingPermissionStep.BLUETOOTH in api31)
        assertFalse(OnboardingPermissionStep.NOTIFICATIONS in api31)
        assertFalse(OnboardingPermissionStep.FULL_SCREEN_CALLS in api31)

        val api33 = OnboardingPermissionFlowPolicy.pendingSteps(snapshot(sdkInt = 33))
        assertTrue(OnboardingPermissionStep.NOTIFICATIONS in api33)
        assertFalse(OnboardingPermissionStep.FULL_SCREEN_CALLS in api33)

        val api35 = OnboardingPermissionFlowPolicy.pendingSteps(snapshot(sdkInt = 35))
        assertTrue(OnboardingPermissionStep.FULL_SCREEN_CALLS in api35)
    }

    @Test
    fun backgroundLocationAppearsOnlyAfterForegroundLocationIsGranted() {
        val withoutLocation = snapshot(sdkInt = 35, location = false)
        assertFalse(
            OnboardingPermissionStep.BACKGROUND_LOCATION in
                OnboardingPermissionFlowPolicy.pendingSteps(withoutLocation),
        )

        val withLocation = snapshot(sdkInt = 35, location = true)
        assertTrue(
            OnboardingPermissionStep.BACKGROUND_LOCATION in
                OnboardingPermissionFlowPolicy.pendingSteps(withLocation),
        )
    }

    @Test
    fun skippingAllStepsAdvancesMonotonicallyAndCompletesWithNull() {
        val snap = snapshot(sdkInt = 35)
        val dismissed = LinkedHashSet<OnboardingPermissionStep>()
        val seen = ArrayList<OnboardingPermissionStep>()

        while (true) {
            val progress = OnboardingPermissionFlowPolicy.currentProgress(snap, dismissed) ?: break
            assertEquals(seen.size + 1, progress.currentIndex)
            assertEquals(8, progress.totalSteps)
            seen += progress.step
            dismissed += progress.step
        }

        assertEquals(8, seen.size)
        assertEquals(8, seen.toSet().size)
        assertNull(OnboardingPermissionFlowPolicy.currentProgress(snap, dismissed))
    }

    @Test
    fun grantingLocationMidFlowUnlocksBackgroundLocationStepCleanly() {
        var snap = snapshot(sdkInt = 35)
        val dismissed = LinkedHashSet<OnboardingPermissionStep>()
        val seen = ArrayList<OnboardingPermissionStep>()

        while (true) {
            val progress = OnboardingPermissionFlowPolicy.currentProgress(snap, dismissed) ?: break
            seen += progress.step
            if (progress.step == OnboardingPermissionStep.LOCATION) {
                snap = snap.copy(locationGranted = true)
            }
            dismissed += progress.step
        }

        assertEquals(9, seen.size)
        assertEquals(OnboardingPermissionStep.BACKGROUND_LOCATION, seen[5])
        assertNull(OnboardingPermissionFlowPolicy.currentProgress(snap, dismissed))
    }

    @Test
    fun alreadyGrantedStepsAreOmittedFromFlow() {
        val allGranted = snapshot(
            sdkInt = 35,
            notifications = true,
            mic = true,
            camera = true,
            bluetooth = true,
            location = true,
            bgLocation = true,
            battery = true,
            fullScreen = true,
            overlay = true,
        )
        assertNull(OnboardingPermissionFlowPolicy.currentProgress(allGranted, emptySet()))
    }

    @Test
    fun bespokeIllustrationsMatchLogoStyleAndStringsAreLocalizedInEnAndFr() {
        val resDir = File(findRepoRoot(), "app/src/main/res")
        val drawables = listOf(
            "ic_onboarding_perm_notifications.xml",
            "ic_onboarding_perm_microphone.xml",
            "ic_onboarding_perm_camera.xml",
            "ic_onboarding_perm_bluetooth.xml",
            "ic_onboarding_perm_location.xml",
            "ic_onboarding_perm_background_location.xml",
            "ic_onboarding_perm_battery.xml",
            "ic_onboarding_perm_fullscreen_calls.xml",
            "ic_onboarding_perm_call_overlay.xml",
        )
        for (name in drawables) {
            val xml = File(resDir, "drawable/$name").readText()
            assertTrue("$name must use 108dp viewport", xml.contains("108dp") && xml.contains("viewportWidth=\"108\""))
            assertTrue("$name must use round stroke caps", xml.contains("strokeLineCap=\"round\""))
            assertTrue("$name must use Relais white + cyan logo palette", xml.contains("#FFFFFF") && xml.contains("#72F2EB"))
        }

        val enStrings = File(resDir, "values/strings.xml").readText()
        val frStrings = File(resDir, "values-fr/strings.xml").readText()
        val keys = listOf(
            "onboarding_continue_btn",
            "onboarding_perm_step_counter",
            "onboarding_perm_accept",
            "onboarding_perm_skip",
            "onboarding_perm_opens_settings",
            "perm_open_settings_toast",
            "onboarding_perm_notifications_title",
            "onboarding_perm_notifications_desc",
            "onboarding_perm_microphone_title",
            "onboarding_perm_microphone_desc",
            "onboarding_perm_camera_title",
            "onboarding_perm_camera_desc",
            "onboarding_perm_bluetooth_title",
            "onboarding_perm_bluetooth_desc",
            "onboarding_perm_location_title",
            "onboarding_perm_location_desc",
            "onboarding_perm_background_location_title",
            "onboarding_perm_background_location_desc",
            "onboarding_perm_battery_title",
            "onboarding_perm_battery_desc",
            "onboarding_perm_fullscreen_calls_title",
            "onboarding_perm_fullscreen_calls_desc",
            "onboarding_perm_call_overlay_title",
            "onboarding_perm_call_overlay_desc",
            "bg_notifications_ok",
            "bg_notifications_needed",
            "calls_perm_banner_title",
            "calls_perm_banner_body",
            "calls_perm_banner_action",
        )
        for (key in keys) {
            assertTrue("EN missing $key", enStrings.contains("name=\"$key\""))
            assertTrue("FR missing $key", frStrings.contains("name=\"$key\""))
        }
    }

    @Test
    fun skippedPermissionsAreNotAutoRequestedAtStartupAndArePromptedAtPointOfUse() {
        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val actSrc = File(mainSrc, "RelaisMainActivity.kt").readText()
        val qrSrc = File(mainSrc, "features/contacts/presentation/QrCodeSheet.kt").readText()
        val locSrc = File(mainSrc, "features/location/presentation/LocationPickerSheet.kt").readText()
        val callActSrc = File(mainSrc, "features/calls/presentation/RelaisCallActivity.kt").readText()
        val callsListSrc = File(mainSrc, "features/calls/presentation/CallsListScreen.kt").readText()
        val bgSrc = File(mainSrc, "features/settings/presentation/BackgroundReliabilityScreen.kt").readText()
        val convActionsSrc = File(mainSrc, "features/messaging/presentation/ConversationActionsSheet.kt").readText()

        assertFalse("RelaisMainActivity must not auto-request POST_NOTIFICATIONS outside onboarding", actSrc.contains("requestNotificationPermissionIfNeeded"))
        assertTrue(actSrc.contains("OnboardingFlowHost("))
        assertTrue(qrSrc.contains("onRequestCameraPermission()"))
        assertTrue(locSrc.contains("onRequestLocationPermission()"))
        assertTrue(callActSrc.contains("BLUETOOTH_CONNECT"))
        assertTrue(callsListSrc.contains("MissingCallDisplayBanner"))
        assertTrue(bgSrc.contains("bg_notifications_needed"))
        assertTrue(convActionsSrc.contains("onRequestNotificationPermission()"))
    }
}
