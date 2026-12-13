package fr.sakemaer.relais.features.onboarding.domain.repository

import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionSnapshot

interface PermissionStatusReader {
    fun captureOnboardingSnapshot(): OnboardingPermissionSnapshot
    fun canUseFullScreenCalls(): Boolean
    fun canDrawOverOtherApps(): Boolean
    fun hasNotificationPermission(): Boolean
    fun hasBluetoothConnectPermission(): Boolean
}
