package fr.sakemaer.relais.features.onboarding.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionSnapshot
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionStep
import fr.sakemaer.relais.ui.RelaisMediaPickerHelper

object AndroidPermissionChecker {

    fun captureOnboardingSnapshot(context: Context): OnboardingPermissionSnapshot =
        OnboardingPermissionSnapshot(
            sdkInt = Build.VERSION.SDK_INT,
            notificationsGranted = hasNotificationPermission(context),
            microphoneGranted = hasMicrophonePermission(context),
            cameraGranted = hasCameraPermission(context),
            bluetoothGranted = hasBluetoothPermissions(context),
            locationGranted = hasLocationPermission(context),
            backgroundLocationGranted = hasBackgroundLocationPermission(context),
            batteryOptimizationIgnored = isIgnoringBatteryOptimizations(context),
            fullScreenCallsGranted = canUseFullScreenCalls(context),
            callOverlayGranted = canDrawOverOtherApps(context),
        )

    fun hasNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun hasMicrophonePermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun hasCameraPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun hasBluetoothPermissions(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun hasBluetoothConnectPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun hasLocationPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasBackgroundLocationPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    fun canUseFullScreenCalls(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.canUseFullScreenIntent() == true
        } else {
            true
        }

    fun canDrawOverOtherApps(context: Context): Boolean =
        Settings.canDrawOverlays(context)

    fun runtimePermissionsFor(
        step: OnboardingPermissionStep,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Array<String> = when (step) {
        OnboardingPermissionStep.NOTIFICATIONS ->
            if (sdkInt >= Build.VERSION_CODES.TIRAMISU) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
        OnboardingPermissionStep.MICROPHONE -> arrayOf(Manifest.permission.RECORD_AUDIO)
        OnboardingPermissionStep.CAMERA -> arrayOf(Manifest.permission.CAMERA)
        OnboardingPermissionStep.BLUETOOTH ->
            if (sdkInt >= Build.VERSION_CODES.S) {
                arrayOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                )
            } else {
                emptyArray()
            }
        OnboardingPermissionStep.LOCATION -> arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        OnboardingPermissionStep.BACKGROUND_LOCATION ->
            if (sdkInt >= Build.VERSION_CODES.Q) arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else emptyArray()
        OnboardingPermissionStep.BATTERY_OPTIMIZATION,
        OnboardingPermissionStep.FULL_SCREEN_CALLS,
        OnboardingPermissionStep.CALL_OVERLAY -> emptyArray()
    }

    /**
     * Builds an Activity-result-safe Intent (no NEW_TASK flag) for special Android settings steps.
     */
    @SuppressLint("BatteryLife")
    fun buildSpecialSettingsIntent(context: Context, step: OnboardingPermissionStep): Intent? = when (step) {
        OnboardingPermissionStep.BATTERY_OPTIMIZATION ->
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        OnboardingPermissionStep.FULL_SCREEN_CALLS ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
            } else {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
            }
        OnboardingPermissionStep.CALL_OVERLAY ->
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
        else -> null
    }

    fun openNotificationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(intent) }.isFailure) {
            RelaisMediaPickerHelper.openAppLocationSettings(context)
        }
    }
}
