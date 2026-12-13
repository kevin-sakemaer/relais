package fr.sakemaer.relais.features.contacts.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.ui.screens.SharedContactsPickerPane

@Composable
fun ContactsPickerSheet(
    contacts: List<ContactModel>,
    forCallOnly: Boolean = false,
    titleOverride: String? = null,
    onSelectSelfNote: (() -> Unit)? = null,
    onSelectContact: (ContactModel) -> Unit,
    onNewGroup: () -> Unit = {},
    onScanQr: () -> Unit = {},
    onShowMyQr: () -> Unit = {},
    useTrailingCloseButton: Boolean = false,
    onBack: () -> Unit,
) {
    val byDest = remember(contacts) { contacts.associateBy { it.destHash } }
    val sharedContacts = remember(contacts) {
        contacts.map { SharedContact(destHash = it.destHash, displayName = it.displayName) }
    }
    SharedContactsPickerPane(
        contacts = sharedContacts,
        forCallOnly = forCallOnly,
        useTrailingCloseButton = useTrailingCloseButton,
        onSelectSelfNote = onSelectSelfNote,
        onSelectContact = { picked -> byDest[picked.destHash]?.let(onSelectContact) },
        onNewGroup = onNewGroup,
        onScanQr = onScanQr,
        onShowMyQr = onShowMyQr,
        onClose = onBack,
        titleOverride = titleOverride,
    )
}
