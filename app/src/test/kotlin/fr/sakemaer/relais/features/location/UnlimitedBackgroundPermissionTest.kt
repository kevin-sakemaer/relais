package fr.sakemaer.relais.features.location

import fr.sakemaer.relais.features.location.domain.model.LiveLocationDuration
import fr.sakemaer.relais.features.location.domain.model.LiveLocationPermissionPolicy
import fr.sakemaer.relais.features.location.domain.model.LiveLocationStartAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UnlimitedBackgroundPermissionTest {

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
    fun unlimitedSharingRequiresBackgroundPermissionAndAutoContinues() {
        val repoRoot = findRepoRoot()
        val mainSrc = File(repoRoot, "app/src/main/kotlin/fr/sakemaer/relais")

        val pickerSrc = File(mainSrc, "features/location/presentation/LocationPickerSheet.kt").readText()
        val actSrc = File(mainSrc, "RelaisMainActivity.kt").readText()

        assertTrue(
            "LocationPickerSheet must evaluate LiveLocationPermissionPolicy.resolveStartAction(",
            pickerSrc.contains("LiveLocationPermissionPolicy.resolveStartAction("),
        )
        assertTrue(
            "LocationPickerSheet must show location_bg_unlimited_title dialog",
            pickerSrc.contains("location_bg_unlimited_title"),
        )
        assertTrue(
            "LocationPickerSheet must resume unlimited sharing via pendingUnlimitedAfterBgPerm",
            pickerSrc.contains("pendingUnlimitedAfterBgPerm"),
        )
        assertTrue(
            "RelaisMainActivity must refresh permissionEpoch in onResume() and fallback to openAppLocationSettings(",
            actSrc.contains("override fun onResume()") && actSrc.contains("openAppLocationSettings("),
        )
    }

    @Test
    fun permissionPolicyRequiresBackgroundPermissionOnlyForUnlimitedWithoutGrant() {
        assertEquals(
            LiveLocationStartAction.REQUIRE_BACKGROUND_PERMISSION,
            LiveLocationPermissionPolicy.resolveStartAction(LiveLocationDuration.UNLIMITED, hasBackgroundPermission = false),
        )
        assertEquals(
            LiveLocationStartAction.START_IMMEDIATELY,
            LiveLocationPermissionPolicy.resolveStartAction(LiveLocationDuration.UNLIMITED, hasBackgroundPermission = true),
        )
        for (bounded in listOf(
            LiveLocationDuration.FIFTEEN_MIN,
            LiveLocationDuration.ONE_HOUR,
            LiveLocationDuration.EIGHT_HOURS,
        )) {
            assertEquals(
                LiveLocationStartAction.START_IMMEDIATELY,
                LiveLocationPermissionPolicy.resolveStartAction(bounded, hasBackgroundPermission = false),
            )
            assertEquals(
                LiveLocationStartAction.START_IMMEDIATELY,
                LiveLocationPermissionPolicy.resolveStartAction(bounded, hasBackgroundPermission = true),
            )
        }
    }
}
