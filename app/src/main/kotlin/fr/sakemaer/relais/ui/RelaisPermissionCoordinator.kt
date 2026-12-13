package fr.sakemaer.relais.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.onboarding.data.AndroidPermissionChecker
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionStep
import fr.sakemaer.relais.service.RelaisNodeService

/**
 * Activity-scoped permission & special-settings launcher coordinator for onboarding and point-of-use prompts.
 */
class RelaisPermissionCoordinator(
    private val activity: ComponentActivity,
    private val onEpochBump: () -> Unit,
    private val onOpenAppSettings: () -> Unit,
) {
    private var pendingPermCallback: (() -> Unit)? = null
    private var pendingOnboardingStepDone: (() -> Unit)? = null
    private var bgLocationRequestedAtMs = 0L
    private var permRequestLaunchedAtMs = 0L
    private var lastRequestedRuntimePerms: Array<String> = emptyArray()

    private val settingsResultLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        onEpochBump()
        pendingOnboardingStepDone?.let { done ->
            pendingOnboardingStepDone = null
            done()
        }
    }

    private val multiPermLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        onEpochBump()
        pendingOnboardingStepDone?.let { done ->
            pendingOnboardingStepDone = null
            pendingPermCallback = null
            bgLocationRequestedAtMs = 0L
            done()
            return@registerForActivityResult
        }
        val elapsed = System.currentTimeMillis() - permRequestLaunchedAtMs
        val bgSuppressed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            results[Manifest.permission.ACCESS_BACKGROUND_LOCATION] == false &&
            bgLocationRequestedAtMs > 0L &&
            (System.currentTimeMillis() - bgLocationRequestedAtMs) < 500L
        bgLocationRequestedAtMs = 0L
        if (bgSuppressed) {
            onOpenAppSettings()
        } else if (results.values.none { it } &&
            elapsed < 350L &&
            lastRequestedRuntimePerms.isNotEmpty() &&
            lastRequestedRuntimePerms.none { activity.shouldShowRequestPermissionRationale(it) }
        ) {
            Toast.makeText(activity, activity.getString(R.string.perm_open_settings_toast), Toast.LENGTH_LONG).show()
            if (Manifest.permission.POST_NOTIFICATIONS in lastRequestedRuntimePerms) {
                AndroidPermissionChecker.openNotificationSettings(activity)
            } else {
                onOpenAppSettings()
            }
        }
        RelaisNodeService.sendAction(activity, RelaisNodeService.ACTION_RELOAD_INTERFACES)
        RelaisNodeService.sendAction(activity, RelaisNodeService.ACTION_REFRESH_LIVE_LOCATION)
        if (results.values.any { it }) pendingPermCallback?.invoke()
        pendingPermCallback = null
    }

    fun launchRuntime(
        perms: Array<String>,
        isBackgroundLocation: Boolean = false,
        onGranted: (() -> Unit)? = null,
    ) {
        if (isBackgroundLocation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            bgLocationRequestedAtMs = System.currentTimeMillis()
        }
        pendingPermCallback = onGranted
        permRequestLaunchedAtMs = System.currentTimeMillis()
        lastRequestedRuntimePerms = perms
        multiPermLauncher.launch(perms)
    }

    fun launchOnboardingStep(step: OnboardingPermissionStep, onDone: () -> Unit) {
        val perms = AndroidPermissionChecker.runtimePermissionsFor(step)
        pendingOnboardingStepDone = onDone
        if (perms.isNotEmpty()) {
            launchRuntime(perms, isBackgroundLocation = step == OnboardingPermissionStep.BACKGROUND_LOCATION)
        } else {
            val intent: Intent? = AndroidPermissionChecker.buildSpecialSettingsIntent(activity, step)
            if (intent == null || runCatching { settingsResultLauncher.launch(intent) }.isFailure) {
                pendingOnboardingStepDone = null
                onDone()
            }
        }
    }

    fun requestBlePermissions() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        } else {
            arrayOf(Manifest.permission.BLUETOOTH, Manifest.permission.BLUETOOTH_ADMIN)
        }
        launchRuntime(perms)
    }
}
