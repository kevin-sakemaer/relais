package fr.sakemaer.relais.features.onboarding.data

import android.content.Context
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionSnapshot
import fr.sakemaer.relais.features.onboarding.domain.repository.PermissionStatusReader

class RelaisPermissionStatusAdapter(
    private val context: Context,
) : PermissionStatusReader {

    override fun captureOnboardingSnapshot(): OnboardingPermissionSnapshot =
        AndroidPermissionChecker.captureOnboardingSnapshot(context)

    override fun canUseFullScreenCalls(): Boolean =
        AndroidPermissionChecker.canUseFullScreenCalls(context)

    override fun canDrawOverOtherApps(): Boolean =
        AndroidPermissionChecker.canDrawOverOtherApps(context)

    override fun hasNotificationPermission(): Boolean =
        AndroidPermissionChecker.hasNotificationPermission(context)

    override fun hasBluetoothConnectPermission(): Boolean =
        AndroidPermissionChecker.hasBluetoothConnectPermission(context)
}
