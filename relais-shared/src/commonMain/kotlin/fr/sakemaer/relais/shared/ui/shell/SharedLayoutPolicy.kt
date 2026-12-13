package fr.sakemaer.relais.shared.ui.shell

import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine

enum class SharedWindowMode {
    COMPACT,
    MEDIUM_SPLIT,
    EXPANDED_SPLIT,
}

enum class SharedMainTab { MESSAGES, CALLS }

enum class SharedSettingsSubRoute { MAIN, PRIVACY, BACKUP, LICENSES, CHANGELOG }

enum class SharedAdvancedSubRoute { HUB, INTERFACES, PROPAGATION, ANNOUNCES, IDENTITY_AUDIO, NOMADNET }

data class SharedActiveConversation(val id: String, val isGroup: Boolean)

sealed interface SharedOverlay {
    data object None : SharedOverlay
    data class Qr(val initialTab: Int = 0) : SharedOverlay
    data class ContactsPicker(val forCall: Boolean = false) : SharedOverlay
    data object Requests : SharedOverlay
    data object ArchivedChats : SharedOverlay
    data class ContactProfile(val destHash: String) : SharedOverlay
    data class SharedMedia(val targetId: String, val isSelfNote: Boolean) : SharedOverlay
    data object CreateGroup : SharedOverlay
    data class GroupInfo(val groupId: String) : SharedOverlay
    data class Settings(val sub: SharedSettingsSubRoute = SharedSettingsSubRoute.MAIN) : SharedOverlay
    data class Advanced(val sub: SharedAdvancedSubRoute = SharedAdvancedSubRoute.HUB) : SharedOverlay
}

data class SharedNavState(
    val selectedTab: SharedMainTab = SharedMainTab.MESSAGES,
    val activeConversation: SharedActiveConversation? = null,
    val overlay: SharedOverlay = SharedOverlay.None,
    val showSearch: Boolean = false,
) {
    fun openConversation(id: String, isGroup: Boolean): SharedNavState = copy(
        selectedTab = SharedMainTab.MESSAGES,
        activeConversation = SharedActiveConversation(id, isGroup),
        overlay = SharedOverlay.None,
        showSearch = false,
    )

    fun navigateBack(): SharedNavState = when {
        overlay is SharedOverlay.Advanced && overlay.sub != SharedAdvancedSubRoute.HUB ->
            copy(overlay = SharedOverlay.Advanced(SharedAdvancedSubRoute.HUB))
        overlay is SharedOverlay.Advanced ->
            copy(overlay = SharedOverlay.Settings(SharedSettingsSubRoute.MAIN))
        overlay is SharedOverlay.Settings && overlay.sub != SharedSettingsSubRoute.MAIN ->
            copy(overlay = SharedOverlay.Settings(SharedSettingsSubRoute.MAIN))
        overlay is SharedOverlay.SharedMedia ->
            copy(
                overlay = if (overlay.isSelfNote) SharedOverlay.None else SharedOverlay.ContactProfile(overlay.targetId),
            )
        overlay != SharedOverlay.None -> copy(overlay = SharedOverlay.None)
        showSearch -> copy(showSearch = false)
        activeConversation != null -> copy(activeConversation = null)
        selectedTab != SharedMainTab.MESSAGES -> copy(selectedTab = SharedMainTab.MESSAGES)
        else -> this
    }
}

enum class SharedSplitDetailContent {
    ACTIVE_CALL,
    GLOBAL_OVERLAY,
    INSPECTOR_ONLY,
    CONVERSATION,
    EMPTY_PLACEHOLDER,
}

object SharedLayoutPolicy {

    const val MEDIUM_SPLIT_MIN_WIDTH_DP = 840
    const val EXPANDED_SPLIT_MIN_WIDTH_DP = 1100
    const val ONBOARDING_CARD_MIN_WIDTH_DP = 600
    const val ONBOARDING_CONTENT_MAX_WIDTH_DP = 480
    const val QR_SCANNER_MIN_SIZE_DP = 240
    const val QR_SCANNER_MAX_SIZE_DP = 360
    const val QR_CONTENT_MAX_WIDTH_DP = 460
    private const val QR_H_PADDING_DP = 40

    fun resolveWindowMode(widthDp: Int): SharedWindowMode = when {
        widthDp >= EXPANDED_SPLIT_MIN_WIDTH_DP -> SharedWindowMode.EXPANDED_SPLIT
        widthDp >= MEDIUM_SPLIT_MIN_WIDTH_DP -> SharedWindowMode.MEDIUM_SPLIT
        else -> SharedWindowMode.COMPACT
    }

    fun useCenteredOnboardingCard(widthDp: Int): Boolean = widthDp >= ONBOARDING_CARD_MIN_WIDTH_DP

    fun isSideInspectorOverlay(overlay: SharedOverlay): Boolean = when (overlay) {
        is SharedOverlay.ContactProfile,
        is SharedOverlay.GroupInfo,
        is SharedOverlay.SharedMedia,
        -> true
        else -> false
    }

    fun isSettingsOverlay(overlay: SharedOverlay): Boolean =
        overlay is SharedOverlay.Settings || overlay is SharedOverlay.Advanced

    fun isQrOverlay(overlay: SharedOverlay): Boolean = overlay is SharedOverlay.Qr

    fun isFullWorkspaceOverlay(overlay: SharedOverlay): Boolean =
        isSettingsOverlay(overlay) || isQrOverlay(overlay)

    fun showInspectorBesideConversation(
        mode: SharedWindowMode,
        overlay: SharedOverlay,
        hasActiveConversation: Boolean,
    ): Boolean = mode == SharedWindowMode.EXPANDED_SPLIT &&
        hasActiveConversation &&
        isSideInspectorOverlay(overlay)

    fun isCallOngoing(state: LxstCallEngine.CallState): Boolean = when (state) {
        LxstCallEngine.CallState.INCOMING_RINGING,
        LxstCallEngine.CallState.OUTGOING_RINGING,
        LxstCallEngine.CallState.ACTIVE,
        -> true
        LxstCallEngine.CallState.IDLE,
        LxstCallEngine.CallState.ENDED,
        -> false
    }

    fun resolveSplitDetailContent(
        mode: SharedWindowMode,
        navState: SharedNavState,
        callState: LxstCallEngine.CallState,
        showCallInDetail: Boolean,
    ): SharedSplitDetailContent {
        if (isCallOngoing(callState) && showCallInDetail) return SharedSplitDetailContent.ACTIVE_CALL
        if (navState.overlay != SharedOverlay.None) {
            return if (isSideInspectorOverlay(navState.overlay)) {
                if (showInspectorBesideConversation(
                        mode,
                        navState.overlay,
                        navState.selectedTab == SharedMainTab.MESSAGES && navState.activeConversation != null,
                    )
                ) {
                    SharedSplitDetailContent.CONVERSATION
                } else {
                    SharedSplitDetailContent.INSPECTOR_ONLY
                }
            } else {
                SharedSplitDetailContent.GLOBAL_OVERLAY
            }
        }
        if (navState.selectedTab == SharedMainTab.MESSAGES && navState.activeConversation != null) {
            return SharedSplitDetailContent.CONVERSATION
        }
        return SharedSplitDetailContent.EMPTY_PLACEHOLDER
    }

    fun selectSplitRailTab(navState: SharedNavState, tab: SharedMainTab): SharedNavState {
        val alreadyOnTab = navState.selectedTab == tab && !isFullWorkspaceOverlay(navState.overlay)
        if (!alreadyOnTab) return SharedNavState(selectedTab = tab)
        val keptOverlay = if (isSideInspectorOverlay(navState.overlay)) navState.overlay else SharedOverlay.None
        return navState.copy(showSearch = false, overlay = keptOverlay)
    }

    fun toggleHeaderInfo(
        navState: SharedNavState,
        convId: String,
        isGroup: Boolean,
        isSelfNote: Boolean,
        mode: SharedWindowMode,
    ): SharedNavState {
        if (mode == SharedWindowMode.EXPANDED_SPLIT) {
            val current = navState.overlay
            val matches = when {
                isGroup -> current is SharedOverlay.GroupInfo && current.groupId.equals(convId, ignoreCase = true)
                isSelfNote -> current is SharedOverlay.SharedMedia && current.isSelfNote && current.targetId.equals(convId, ignoreCase = true)
                else -> (current is SharedOverlay.ContactProfile && current.destHash.equals(convId, ignoreCase = true)) ||
                    (current is SharedOverlay.SharedMedia && !current.isSelfNote && current.targetId.equals(convId, ignoreCase = true))
            }
            if (matches) return navState.copy(overlay = SharedOverlay.None)
        }
        return navState.copy(
            overlay = when {
                isGroup -> SharedOverlay.GroupInfo(convId)
                isSelfNote -> SharedOverlay.SharedMedia(convId, isSelfNote = true)
                else -> SharedOverlay.ContactProfile(convId)
            },
        )
    }

    fun qrScannerMaxSideDp(availableWidthDp: Int, availableHeightDp: Int): Int {
        val wBound = (availableWidthDp - QR_H_PADDING_DP).coerceAtLeast(QR_SCANNER_MIN_SIZE_DP)
        val hBound = (availableHeightDp * 56 / 100).coerceAtLeast(QR_SCANNER_MIN_SIZE_DP)
        return minOf(QR_SCANNER_MAX_SIZE_DP, wBound, hBound)
    }
}
