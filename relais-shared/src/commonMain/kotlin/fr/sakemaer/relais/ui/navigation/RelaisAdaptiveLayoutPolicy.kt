package fr.sakemaer.relais.ui.navigation

import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine

enum class RelaisWindowMode {
    COMPACT,
    MEDIUM_SPLIT,
    EXPANDED_SPLIT,
}

enum class SplitDetailContent {
    ACTIVE_CALL,
    GLOBAL_OVERLAY,
    INSPECTOR_ONLY,
    CONVERSATION,
    EMPTY_PLACEHOLDER,
}

/**
 * Pure Kotlin adaptive layout policy for phone (compact), tablet (medium split),
 * and wide tablet/desktop (expanded 3-pane + side-inspector) window sizes.
 */
object RelaisAdaptiveLayoutPolicy {

    const val MEDIUM_SPLIT_MIN_WIDTH_DP = 840
    const val EXPANDED_SPLIT_MIN_WIDTH_DP = 1100
    const val ONBOARDING_CARD_MIN_WIDTH_DP = 600
    const val ONBOARDING_CONTENT_MAX_WIDTH_DP = 480
    const val ONBOARDING_PERMISSION_MAX_HEIGHT_DP = 660
    const val QR_SCANNER_MIN_SIZE_DP = 240
    const val QR_SCANNER_MAX_SIZE_DP = 360
    const val QR_CONTENT_MAX_WIDTH_DP = 460
    private const val QR_SCANNER_HORIZONTAL_PADDING_DP = 40

    fun resolveWindowMode(widthDp: Int): RelaisWindowMode = when {
        widthDp >= EXPANDED_SPLIT_MIN_WIDTH_DP -> RelaisWindowMode.EXPANDED_SPLIT
        widthDp >= MEDIUM_SPLIT_MIN_WIDTH_DP -> RelaisWindowMode.MEDIUM_SPLIT
        else -> RelaisWindowMode.COMPACT
    }

    fun isSplitLayout(mode: RelaisWindowMode): Boolean = mode != RelaisWindowMode.COMPACT

    fun useCenteredOnboardingCard(widthDp: Int): Boolean = widthDp >= ONBOARDING_CARD_MIN_WIDTH_DP

    fun isSideInspectorOverlay(overlay: RelaisOverlayDestination): Boolean = when (overlay) {
        is RelaisOverlayDestination.ContactProfile,
        is RelaisOverlayDestination.GroupInfo,
        is RelaisOverlayDestination.SharedMedia,
        -> true
        else -> false
    }

    fun showInspectorBesideConversation(
        mode: RelaisWindowMode,
        overlay: RelaisOverlayDestination,
        hasActiveConversation: Boolean,
    ): Boolean = mode == RelaisWindowMode.EXPANDED_SPLIT &&
        hasActiveConversation &&
        isSideInspectorOverlay(overlay)

    fun toggleHeaderInfo(
        navState: RelaisNavState,
        convId: String,
        isGroup: Boolean,
        isSelfNote: Boolean,
        mode: RelaisWindowMode,
    ): RelaisNavState {
        if (mode == RelaisWindowMode.EXPANDED_SPLIT) {
            val current = navState.overlay
            val alreadyMatches = when {
                isGroup -> current is RelaisOverlayDestination.GroupInfo &&
                    current.groupId.equals(convId, ignoreCase = true)
                isSelfNote -> current is RelaisOverlayDestination.SharedMedia &&
                    current.isSelfNote &&
                    current.targetId.equals(convId, ignoreCase = true)
                else -> (current is RelaisOverlayDestination.ContactProfile &&
                    current.destHash.equals(convId, ignoreCase = true)) ||
                    (current is RelaisOverlayDestination.SharedMedia &&
                        !current.isSelfNote &&
                        current.targetId.equals(convId, ignoreCase = true))
            }
            if (alreadyMatches) {
                return navState.closeOverlay()
            }
        }
        return navState.openHeaderInfo(convId, isGroup, isSelfNote)
    }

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
        mode: RelaisWindowMode,
        navState: RelaisNavState,
        callState: LxstCallEngine.CallState,
        showCallInDetail: Boolean,
    ): SplitDetailContent {
        if (isCallOngoing(callState) && showCallInDetail) {
            return SplitDetailContent.ACTIVE_CALL
        }
        if (navState.overlay != RelaisOverlayDestination.None) {
            return if (isSideInspectorOverlay(navState.overlay)) {
                val hasMessagesConversation = navState.selectedTab == RelaisMainTab.MESSAGES &&
                    navState.activeConversation != null
                if (showInspectorBesideConversation(mode, navState.overlay, hasMessagesConversation)) {
                    SplitDetailContent.CONVERSATION
                } else {
                    SplitDetailContent.INSPECTOR_ONLY
                }
            } else {
                SplitDetailContent.GLOBAL_OVERLAY
            }
        }
        if (navState.selectedTab == RelaisMainTab.MESSAGES && navState.activeConversation != null) {
            return SplitDetailContent.CONVERSATION
        }
        return SplitDetailContent.EMPTY_PLACEHOLDER
    }

    fun shouldShowCompactReturnToCallBanner(
        callState: LxstCallEngine.CallState,
        detailContent: SplitDetailContent,
    ): Boolean = isCallOngoing(callState) && detailContent != SplitDetailContent.ACTIVE_CALL

    fun shouldLaunchSeparateCallActivity(
        isSplitLayoutForeground: Boolean,
        isAppInForeground: Boolean,
    ): Boolean = !(isSplitLayoutForeground && isAppInForeground)

    fun isSettingsOverlay(overlay: RelaisOverlayDestination): Boolean = when (overlay) {
        is RelaisOverlayDestination.Settings,
        is RelaisOverlayDestination.Advanced,
        -> true
        else -> false
    }

    fun isQrOverlay(overlay: RelaisOverlayDestination): Boolean = overlay is RelaisOverlayDestination.Qr

    fun isFullWorkspaceOverlay(overlay: RelaisOverlayDestination): Boolean =
        isSettingsOverlay(overlay) || isQrOverlay(overlay)

    fun qrScannerMaxSideDp(availableWidthDp: Int, availableHeightDp: Int): Int {
        val widthBound = (availableWidthDp - QR_SCANNER_HORIZONTAL_PADDING_DP).coerceAtLeast(QR_SCANNER_MIN_SIZE_DP)
        val heightBound = (availableHeightDp * 56 / 100).coerceAtLeast(QR_SCANNER_MIN_SIZE_DP)
        return minOf(QR_SCANNER_MAX_SIZE_DP, widthBound, heightBound)
    }

    fun selectSplitRailTab(navState: RelaisNavState, tab: RelaisMainTab): RelaisNavState {
        val alreadyOnTab = navState.selectedTab == tab && !isFullWorkspaceOverlay(navState.overlay)
        if (!alreadyOnTab) {
            return RelaisNavState(selectedTab = tab)
        }
        val keptOverlay = if (isSideInspectorOverlay(navState.overlay)) {
            navState.overlay
        } else {
            RelaisOverlayDestination.None
        }
        return navState.copy(
            showSearch = false,
            overlay = keptOverlay,
        )
    }

    fun resolveVisibleConversation(
        mode: RelaisWindowMode,
        navState: RelaisNavState,
        callState: LxstCallEngine.CallState,
        showCallInDetail: Boolean,
    ): ActiveConversation? = when (mode) {
        RelaisWindowMode.COMPACT ->
            if (navState.overlay == RelaisOverlayDestination.None) navState.activeConversation else null
        RelaisWindowMode.MEDIUM_SPLIT,
        RelaisWindowMode.EXPANDED_SPLIT,
        -> if (resolveSplitDetailContent(mode, navState, callState, showCallInDetail) == SplitDetailContent.CONVERSATION) {
            navState.activeConversation
        } else {
            null
        }
    }
}
