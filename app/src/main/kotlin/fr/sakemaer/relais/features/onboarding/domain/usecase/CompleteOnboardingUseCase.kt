package fr.sakemaer.relais.features.onboarding.domain.usecase

interface OnboardingRepository {
    fun ensureLocalIdentity(displayName: String, avatarPath: String): Boolean
    fun completeOnboarding(displayName: String, avatarPath: String)
}

class CompleteOnboardingUseCase(
    private val repository: OnboardingRepository,
) {
    fun prepareIdentity(rawDisplayName: String, avatarPath: String = ""): Boolean {
        val cleanName = rawDisplayName.trim()
        if (cleanName.isEmpty()) return false
        return repository.ensureLocalIdentity(cleanName, avatarPath)
    }

    fun execute(rawDisplayName: String, avatarPath: String = ""): Boolean {
        val cleanName = rawDisplayName.trim()
        if (cleanName.isEmpty()) return false
        if (!repository.ensureLocalIdentity(cleanName, avatarPath)) return false
        repository.completeOnboarding(cleanName, avatarPath)
        return true
    }
}
