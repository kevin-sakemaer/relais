package fr.sakemaer.relais.features.privacy.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import fr.sakemaer.relais.features.messaging.domain.model.MessageRequestPreview
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedMessageRequest
import fr.sakemaer.relais.shared.ui.screens.SharedMessageRequestsPane

@Composable
fun MessageRequestsScreen(
    requests: List<MessageRequestPreview>,
    onAccept: (String) -> Unit,
    onDelete: (String) -> Unit,
    onBlock: (String) -> Unit,
    useTrailingCloseButton: Boolean = false,
    onBack: () -> Unit,
) {
    val sharedRequests = remember(requests) {
        requests.map {
            SharedMessageRequest(
                contact = SharedContact(destHash = it.contact.destHash, displayName = it.contact.displayName),
                previewText = it.previewText,
                hadHiddenMedia = it.hadHiddenMedia,
            )
        }
    }
    SharedMessageRequestsPane(
        requests = sharedRequests,
        useTrailingCloseButton = useTrailingCloseButton,
        onAccept = onAccept,
        onDelete = onDelete,
        onBlock = onBlock,
        onClose = onBack,
    )
}
