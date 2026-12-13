package fr.sakemaer.relais.features.settings.domain.model

import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings

data class AppSettingsSnapshot(
    val displayName: String,
    val lxmfDestHash: String,
    val identityHash: String,
    val publicKeyHex: String,
    val onboardingDone: Boolean,
    val themeModeCode: String,
    val dynamicColors: Boolean,
    val liveLocationInterval: LiveLocationInterval,
    val privacySettings: PrivacySettings,
    val ecoEnergyMode: Boolean,
    val propagationMode: String,
    val propagationNode: String,
    val callModeId: Int,
    val callProfileId: Int,
)
