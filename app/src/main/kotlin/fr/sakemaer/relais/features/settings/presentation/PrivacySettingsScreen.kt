package fr.sakemaer.relais.features.settings.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.ui.screens.SharedPrivacySettingsScreen

@Composable
fun PrivacySettingsScreen(
    settings: PrivacySettings,
    blockedContacts: List<ContactModel>,
    onToggleAllowUnknownMessages: (Boolean) -> Unit,
    onToggleAllowUnknownCalls: (Boolean) -> Unit,
    onToggleTypingIndicators: (Boolean) -> Unit,
    onUnblockContact: (destHash: String) -> Unit,
    onBack: () -> Unit,
) {
    val sharedBlocked = remember(blockedContacts) {
        blockedContacts.map { SharedContact(destHash = it.destHash, displayName = it.displayName) }
    }
    SharedPrivacySettingsScreen(
        settings = settings,
        blockedContacts = sharedBlocked,
        onToggleAllowUnknownMessages = onToggleAllowUnknownMessages,
        onToggleAllowUnknownCalls = onToggleAllowUnknownCalls,
        onToggleTypingIndicators = onToggleTypingIndicators,
        onUnblockContact = onUnblockContact,
        onBack = onBack,
    )
}
