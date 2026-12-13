package fr.sakemaer.relais.ui.navigation

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun RelaisPredictiveBackHost(
    navState: RelaisNavState,
    overrideBackEnabled: Boolean,
    onOverrideBack: () -> Unit,
    onCommitNavBack: () -> Unit,
    renderScreen: @Composable (RelaisNavState) -> Unit,
) {
    val backProgressAnim = remember { Animatable(0f) }
    var backFromRightEdge by remember { mutableStateOf(false) }
    var isBackGestureActive by remember { mutableStateOf(false) }
    var skipNextTransition by remember { mutableStateOf(false) }

    PredictiveBackHandler(enabled = overrideBackEnabled || navState.canNavigateBack) { progressFlow ->
        if (overrideBackEnabled) {
            try {
                progressFlow.collect { }
                onOverrideBack()
            } catch (_: CancellationException) {
            }
            return@PredictiveBackHandler
        }
        isBackGestureActive = true
        try {
            progressFlow.collect { event ->
                backFromRightEdge = event.swipeEdge == BackEventCompat.EDGE_RIGHT
                backProgressAnim.snapTo(event.progress)
            }
            skipNextTransition = true
            onCommitNavBack()
        } catch (_: CancellationException) {
            backProgressAnim.animateTo(
                targetValue = 0f,
                animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = Spring.DampingRatioNoBouncy),
            )
        } finally {
            isBackGestureActive = false
            backProgressAnim.snapTo(0f)
        }
    }

    val backProgress = backProgressAnim.value
    val visuals = RelaisNavTransitionPolicy.computePredictiveBackVisuals(backProgress, backFromRightEdge)
    val showUnderlay = isBackGestureActive && backProgress > 0f && !overrideBackEnabled
    val currentRoute = RelaisNavTransitionPolicy.routeOf(navState)

    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalRelaisSharedTransitionScope provides this) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (showUnderlay) {
                    val underState = remember(navState) { navState.navigateBack() }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = visuals.underScale
                                scaleY = visuals.underScale
                            },
                    ) {
                        CompositionLocalProvider(
                            LocalRelaisPredictiveBackActive provides true,
                            LocalRelaisAnimatedVisibilityScope provides null,
                        ) {
                            renderScreen(underState)
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = visuals.underScrimAlpha)),
                        )
                    }
                }

                AnimatedContent(
                    targetState = currentRoute,
                    modifier = if (showUnderlay) {
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = visuals.topScale
                                scaleY = visuals.topScale
                                translationX = size.width * visuals.topTranslationXFraction
                                shadowElevation = visuals.topShadowDp.dp.toPx()
                                shape = RoundedCornerShape(visuals.topCornerRadiusDp.dp)
                                clip = true
                            }
                    } else {
                        Modifier.fillMaxSize()
                    },
                    transitionSpec = {
                        if (skipNextTransition) {
                            skipNextTransition = false
                            fadeIn(tween(75)) togetherWith fadeOut(tween(75))
                        } else {
                            when (RelaisNavTransitionPolicy.classifyRouteTransition(initialState, targetState)) {
                                NavTransitionStyle.FORWARD ->
                                    (slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { it / 5 } + fadeIn(tween(220)))
                                        .togetherWith(slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { -it / 10 } + fadeOut(tween(180)))
                                        .apply { targetContentZIndex = 1f }
                                NavTransitionStyle.BACK ->
                                    (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 10 } + fadeIn(tween(200)))
                                        .togetherWith(slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 5 } + fadeOut(tween(180)))
                                        .apply { targetContentZIndex = 0f }
                                NavTransitionStyle.MODAL_OPEN ->
                                    (slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 8 } + fadeIn(tween(200)))
                                        .togetherWith(fadeOut(tween(150)))
                                        .apply { targetContentZIndex = 1f }
                                NavTransitionStyle.MODAL_CLOSE ->
                                    fadeIn(tween(180))
                                        .togetherWith(slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { it / 8 } + fadeOut(tween(180)))
                                        .apply { targetContentZIndex = 0f }
                                NavTransitionStyle.TAB_SWITCH,
                                NavTransitionStyle.NONE,
                                -> fadeIn(tween(180)) togetherWith fadeOut(tween(130))
                            }
                        }
                    },
                    label = "RelaisRootNavigation",
                ) { targetRoute ->
                    val routeState = when (targetRoute) {
                        RelaisScreenRoute.Home -> RelaisNavState(selectedTab = navState.selectedTab)
                        RelaisScreenRoute.Search -> RelaisNavState(selectedTab = navState.selectedTab, showSearch = true)
                        is RelaisScreenRoute.Conversation -> RelaisNavState(
                            selectedTab = navState.selectedTab,
                            activeConversation = ActiveConversation(targetRoute.id, targetRoute.isGroup),
                        )
                        is RelaisScreenRoute.Overlay -> RelaisNavState(
                            selectedTab = navState.selectedTab,
                            activeConversation = navState.activeConversation,
                            overlay = targetRoute.destination,
                        )
                    }
                    CompositionLocalProvider(
                        LocalRelaisAnimatedVisibilityScope provides this,
                        LocalRelaisPredictiveBackActive provides isBackGestureActive,
                    ) {
                        renderScreen(routeState)
                    }
                }
            }
        }
    }
}
