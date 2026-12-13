package fr.sakemaer.relais.ui.navigation

import fr.sakemaer.relais.features.advanced.presentation.AdvancedSubRoute

enum class RelaisMainTab { MESSAGES, CALLS }

enum class SettingsSubRoute { MAIN, PRIVACY, BACKGROUND, BACKUP, LICENSES, CHANGELOG }

data class ActiveConversation(
    val id: String,
    val isGroup: Boolean,
)

sealed interface RelaisOverlayDestination {
    data object None : RelaisOverlayDestination
    data class Qr(val initialTab: Int = 0) : RelaisOverlayDestination
    data class ContactsPicker(val forCall: Boolean = false) : RelaisOverlayDestination
    data object Requests : RelaisOverlayDestination
    data object ArchivedChats : RelaisOverlayDestination
    data class ContactProfile(val destHash: String) : RelaisOverlayDestination
    data class SharedMedia(val targetId: String, val isSelfNote: Boolean) : RelaisOverlayDestination
    data object CreateGroup : RelaisOverlayDestination
    data class GroupInfo(val groupId: String) : RelaisOverlayDestination
    data class Settings(val sub: SettingsSubRoute = SettingsSubRoute.MAIN) : RelaisOverlayDestination
    data class Advanced(val sub: AdvancedSubRoute = AdvancedSubRoute.HUB) : RelaisOverlayDestination
}

data class RelaisNavState(
    val selectedTab: RelaisMainTab = RelaisMainTab.MESSAGES,
    val activeConversation: ActiveConversation? = null,
    val overlay: RelaisOverlayDestination = RelaisOverlayDestination.None,
    val showSearch: Boolean = false,
) {
    val canNavigateBack: Boolean
        get() = overlay != RelaisOverlayDestination.None ||
            activeConversation != null ||
            showSearch ||
            selectedTab != RelaisMainTab.MESSAGES

    fun navigateBack(): RelaisNavState = when {
        overlay is RelaisOverlayDestination.Advanced && overlay.sub != AdvancedSubRoute.HUB ->
            copy(overlay = RelaisOverlayDestination.Advanced(AdvancedSubRoute.HUB))
        overlay is RelaisOverlayDestination.Advanced ->
            copy(overlay = RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN))
        overlay is RelaisOverlayDestination.Settings && overlay.sub != SettingsSubRoute.MAIN ->
            copy(overlay = RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN))
        overlay is RelaisOverlayDestination.SharedMedia ->
            copy(
                overlay = if (overlay.isSelfNote) {
                    RelaisOverlayDestination.None
                } else {
                    RelaisOverlayDestination.ContactProfile(overlay.targetId)
                },
            )
        overlay != RelaisOverlayDestination.None -> copy(overlay = RelaisOverlayDestination.None)
        activeConversation != null -> copy(activeConversation = null)
        showSearch -> copy(showSearch = false)
        selectedTab != RelaisMainTab.MESSAGES -> copy(selectedTab = RelaisMainTab.MESSAGES)
        else -> this
    }

    fun openConversation(id: String, isGroup: Boolean): RelaisNavState =
        copy(
            selectedTab = RelaisMainTab.MESSAGES,
            activeConversation = ActiveConversation(id, isGroup),
            overlay = RelaisOverlayDestination.None,
            showSearch = false,
        )

    fun openOverlay(dest: RelaisOverlayDestination): RelaisNavState = copy(overlay = dest)

    fun closeOverlay(): RelaisNavState = copy(overlay = RelaisOverlayDestination.None)

    fun openHeaderInfo(convId: String, isGroup: Boolean, isSelfNote: Boolean): RelaisNavState =
        copy(
            overlay = when {
                isGroup -> RelaisOverlayDestination.GroupInfo(convId)
                isSelfNote -> RelaisOverlayDestination.SharedMedia(convId, isSelfNote = true)
                else -> RelaisOverlayDestination.ContactProfile(convId)
            },
        )
}
