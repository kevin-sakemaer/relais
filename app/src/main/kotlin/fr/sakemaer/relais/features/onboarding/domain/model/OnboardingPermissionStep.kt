package fr.sakemaer.relais.features.onboarding.domain.model

enum class OnboardingPermissionStep {
    NOTIFICATIONS,
    MICROPHONE,
    CAMERA,
    BLUETOOTH,
    LOCATION,
    BACKGROUND_LOCATION,
    BATTERY_OPTIMIZATION,
    FULL_SCREEN_CALLS,
    CALL_OVERLAY,
}

data class OnboardingPermissionSnapshot(
    val sdkInt: Int,
    val notificationsGranted: Boolean,
    val microphoneGranted: Boolean,
    val cameraGranted: Boolean,
    val bluetoothGranted: Boolean,
    val locationGranted: Boolean,
    val backgroundLocationGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val fullScreenCallsGranted: Boolean,
    val callOverlayGranted: Boolean,
)

data class OnboardingPermissionProgress(
    val step: OnboardingPermissionStep,
    val currentIndex: Int,
    val totalSteps: Int,
)

object OnboardingPermissionFlowPolicy {

    fun isApplicable(step: OnboardingPermissionStep, sdkInt: Int): Boolean = when (step) {
        OnboardingPermissionStep.NOTIFICATIONS -> sdkInt >= 33
        OnboardingPermissionStep.MICROPHONE -> true
        OnboardingPermissionStep.CAMERA -> true
        OnboardingPermissionStep.BLUETOOTH -> sdkInt >= 31
        OnboardingPermissionStep.LOCATION -> true
        OnboardingPermissionStep.BACKGROUND_LOCATION -> sdkInt >= 29
        OnboardingPermissionStep.BATTERY_OPTIMIZATION -> true
        OnboardingPermissionStep.FULL_SCREEN_CALLS -> sdkInt >= 34
        OnboardingPermissionStep.CALL_OVERLAY -> true
    }

    fun isGranted(step: OnboardingPermissionStep, snapshot: OnboardingPermissionSnapshot): Boolean {
        if (!isApplicable(step, snapshot.sdkInt)) return true
        return when (step) {
            OnboardingPermissionStep.NOTIFICATIONS -> snapshot.notificationsGranted
            OnboardingPermissionStep.MICROPHONE -> snapshot.microphoneGranted
            OnboardingPermissionStep.CAMERA -> snapshot.cameraGranted
            OnboardingPermissionStep.BLUETOOTH -> snapshot.bluetoothGranted
            OnboardingPermissionStep.LOCATION -> snapshot.locationGranted
            OnboardingPermissionStep.BACKGROUND_LOCATION -> snapshot.backgroundLocationGranted
            OnboardingPermissionStep.BATTERY_OPTIMIZATION -> snapshot.batteryOptimizationIgnored
            OnboardingPermissionStep.FULL_SCREEN_CALLS -> snapshot.fullScreenCallsGranted
            OnboardingPermissionStep.CALL_OVERLAY -> snapshot.callOverlayGranted
        }
    }

    fun opensAndroidSettings(step: OnboardingPermissionStep, sdkInt: Int): Boolean = when (step) {
        OnboardingPermissionStep.FULL_SCREEN_CALLS,
        OnboardingPermissionStep.CALL_OVERLAY -> true
        OnboardingPermissionStep.BACKGROUND_LOCATION -> sdkInt >= 30
        else -> false
    }

    fun pendingSteps(
        snapshot: OnboardingPermissionSnapshot,
        dismissed: Set<OnboardingPermissionStep> = emptySet(),
    ): List<OnboardingPermissionStep> = OnboardingPermissionStep.entries.filter { step ->
        isEligible(step, snapshot) &&
            !isGranted(step, snapshot) &&
            step !in dismissed
    }

    fun currentProgress(
        snapshot: OnboardingPermissionSnapshot,
        dismissed: Set<OnboardingPermissionStep>,
    ): OnboardingPermissionProgress? {
        val remaining = pendingSteps(snapshot, dismissed)
        if (remaining.isEmpty()) return null
        val completedCount = dismissed.count { isEligible(it, snapshot) }
        return OnboardingPermissionProgress(
            step = remaining.first(),
            currentIndex = completedCount + 1,
            totalSteps = completedCount + remaining.size,
        )
    }

    private fun isEligible(
        step: OnboardingPermissionStep,
        snapshot: OnboardingPermissionSnapshot,
    ): Boolean = isApplicable(step, snapshot.sdkInt) &&
        (step != OnboardingPermissionStep.BACKGROUND_LOCATION || snapshot.locationGranted)
}
