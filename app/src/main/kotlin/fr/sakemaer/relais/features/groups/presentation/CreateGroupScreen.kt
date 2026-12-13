package fr.sakemaer.relais.features.groups.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.ui.screens.SharedCreateGroupPane

@Composable
fun CreateGroupScreen(
    trustedContacts: List<ContactModel>,
    onCreateGroup: (name: String, memberDests: List<String>) -> Unit,
    useTrailingCloseButton: Boolean = false,
    onBack: () -> Unit,
) {
    val sharedContacts = remember(trustedContacts) {
        trustedContacts.map { SharedContact(destHash = it.destHash, displayName = it.displayName) }
    }
    SharedCreateGroupPane(
        trustedContacts = sharedContacts,
        useTrailingCloseButton = useTrailingCloseButton,
        onCreateGroup = onCreateGroup,
        onClose = onBack,
    )
}
