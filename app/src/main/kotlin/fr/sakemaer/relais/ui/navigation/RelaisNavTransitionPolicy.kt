package fr.sakemaer.relais.ui.navigation

import fr.sakemaer.relais.features.advanced.presentation.AdvancedSubRoute

enum class NavTransitionStyle {
    FORWARD,
    BACK,
    MODAL_OPEN,
    MODAL_CLOSE,
    TAB_SWITCH,
    NONE,
}

sealed interface RelaisScreenRoute {
    data object Home : RelaisScreenRoute
    data object Search : RelaisScreenRoute
    data class Conversation(val id: String, val isGroup: Boolean) : RelaisScreenRoute
    data class Overlay(val destination: RelaisOverlayDestination) : RelaisScreenRoute
}

data class PredictiveBackVisuals(
    val topScale: Float,
    val topCornerRadiusDp: Float,
    val topTranslationXFraction: Float,
    val topShadowDp: Float,
    val underScale: Float,
    val underScrimAlpha: Float,
)

/**
 * Pure policy classifying route transition directions and computing Android 15-style
 * Predictive Back shrinking-card geometry.
 */
object RelaisNavTransitionPolicy {

    fun routeOf(state: RelaisNavState): RelaisScreenRoute {
        val activeConv = state.activeConversation
        return when {
            state.overlay != RelaisOverlayDestination.None -> RelaisScreenRoute.Overlay(state.overlay)
            activeConv != null -> RelaisScreenRoute.Conversation(
                id = activeConv.id,
                isGroup = activeConv.isGroup,
            )
            state.showSearch -> RelaisScreenRoute.Search
            else -> RelaisScreenRoute.Home
        }
    }

    fun isModalOverlay(overlay: RelaisOverlayDestination): Boolean = when (overlay) {
        is RelaisOverlayDestination.Qr,
        is RelaisOverlayDestination.ContactsPicker,
        RelaisOverlayDestination.CreateGroup,
        -> true
        else -> false
    }

    fun screenDepth(route: RelaisScreenRoute): Int = when (route) {
        RelaisScreenRoute.Home -> 0
        RelaisScreenRoute.Search,
        is RelaisScreenRoute.Conversation,
        -> 1
        is RelaisScreenRoute.Overlay -> when (val d = route.destination) {
            is RelaisOverlayDestination.Qr,
            is RelaisOverlayDestination.ContactsPicker,
            RelaisOverlayDestination.Requests,
            RelaisOverlayDestination.ArchivedChats,
            RelaisOverlayDestination.CreateGroup,
            -> 1
            is RelaisOverlayDestination.Settings -> if (d.sub == SettingsSubRoute.MAIN) 1 else 2
            is RelaisOverlayDestination.ContactProfile,
            is RelaisOverlayDestination.GroupInfo,
            -> 2
            is RelaisOverlayDestination.SharedMedia -> if (d.isSelfNote) 2 else 3
            is RelaisOverlayDestination.Advanced -> if (d.sub == AdvancedSubRoute.HUB) 2 else 3
            RelaisOverlayDestination.None -> 0
        }
    }

    fun classifyRouteTransition(
        from: RelaisScreenRoute,
        to: RelaisScreenRoute,
    ): NavTransitionStyle {
        if (from == to) return NavTransitionStyle.NONE
        val fromDepth = screenDepth(from)
        val toDepth = screenDepth(to)
        return when {
            to is RelaisScreenRoute.Overlay && isModalOverlay(to.destination) && toDepth >= fromDepth ->
                NavTransitionStyle.MODAL_OPEN
            from is RelaisScreenRoute.Overlay && isModalOverlay(from.destination) && toDepth <= fromDepth ->
                NavTransitionStyle.MODAL_CLOSE
            toDepth > fromDepth -> NavTransitionStyle.FORWARD
            toDepth < fromDepth -> NavTransitionStyle.BACK
            else -> NavTransitionStyle.FORWARD
        }
    }

    fun computePredictiveBackVisuals(
        progress: Float,
        swipeFromRightEdge: Boolean,
    ): PredictiveBackVisuals {
        val p = progress.coerceIn(0f, 1f)
        val eased = 1f - (1f - p) * (1f - p)
        val dir = if (swipeFromRightEdge) -1f else 1f
        return PredictiveBackVisuals(
            topScale = 1f - 0.12f * eased,
            topCornerRadiusDp = 28f * eased,
            topTranslationXFraction = dir * 0.06f * eased,
            topShadowDp = 12f * eased,
            underScale = 0.96f + 0.04f * eased,
            underScrimAlpha = 0.18f * (1f - eased),
        )
    }
}
