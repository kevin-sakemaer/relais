package fr.sakemaer.relais.features.contacts.presentation

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.location.presentation.OutboundLiveLocationCard
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.ui.screens.SharedContactProfileScreen
import fr.sakemaer.relais.ui.navigation.relaisSharedAvatar
import fr.sakemaer.relais.ui.navigation.relaisSharedTitle

@Composable
fun ContactProfileScreen(
    contact: ContactModel,
    otherTrustedContacts: List<ContactModel>,
    hasTelemetry: Boolean = false,
    isTelemetryLiveNow: Boolean = false,
    activeOutboundLiveSession: LiveLocationSession? = null,
    announcedNameOverride: String? = null,
    sharedMediaCount: Int = 0,
    onCall: () -> Unit,
    onCopyAddress: () -> Unit = {},
    onRename: (String) -> Unit = {},
    onClearCustomName: () -> Unit = {},
    onShareLocation: () -> Unit,
    onStopLiveLocation: () -> Unit = {},
    onViewTelemetry: () -> Unit = {},
    onOpenSharedMedia: () -> Unit = {},
    onIntroduceTo: (otherDestHash: String, note: String) -> Unit,
    onBlock: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    onAcceptContact: (() -> Unit)? = null,
    useTrailingCloseButton: Boolean = false,
    effectiveMediaProfile: EffectiveMediaProfile? = null,
) {
    val sharedOtherContacts = remember(otherTrustedContacts) {
        otherTrustedContacts.map { c ->
            SharedContact(
                destHash = c.destHash,
                displayName = c.displayName,
                identityHash = c.identityHash,
                publicKeyHex = c.publicKeyHex,
                isBlocked = c.trustLevel == ContactTrustLevel.BLOCKED,
                isTrusted = c.trustLevel == ContactTrustLevel.TRUSTED,
                announcedName = c.announcedName,
                customName = c.customName,
                supportsReadReceipts = c.supportsReadReceipts,
            )
        }
    }

    SharedContactProfileScreen(
        destHash = contact.destHash,
        displayName = contact.displayName,
        customName = contact.customName,
        announcedName = contact.announcedName,
        isTrusted = contact.trustLevel == ContactTrustLevel.TRUSTED,
        otherTrustedContacts = sharedOtherContacts,
        hasTelemetry = hasTelemetry,
        isTelemetryLiveNow = isTelemetryLiveNow,
        isSharingOutboundLiveLocation = activeOutboundLiveSession != null,
        announcedNameOverride = announcedNameOverride,
        sharedMediaCount = sharedMediaCount,
        onCall = onCall,
        onCopyAddress = onCopyAddress,
        onRename = onRename,
        onClearCustomName = onClearCustomName,
        onShareLocation = onShareLocation,
        onViewTelemetry = onViewTelemetry,
        onOpenSharedMedia = onOpenSharedMedia,
        onIntroduceTo = onIntroduceTo,
        onBlock = onBlock,
        onDelete = onDelete,
        onBack = onBack,
        onAcceptContact = onAcceptContact,
        useTrailingCloseButton = useTrailingCloseButton,
        effectiveMediaProfile = effectiveMediaProfile,
        avatarModifier = Modifier.relaisSharedAvatar(contact.destHash),
        titleModifier = Modifier.relaisSharedTitle(contact.destHash),
        outboundLiveLocationSlot = activeOutboundLiveSession?.let { session ->
            {
                OutboundLiveLocationCard(
                    session = session,
                    onStop = onStopLiveLocation,
                    onClick = onShareLocation,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        },
    )
}
