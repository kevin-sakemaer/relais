package fr.sakemaer.relais.ui.navigation

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalRelaisSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

val LocalRelaisAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

val LocalRelaisPredictiveBackActive = compositionLocalOf { false }

object RelaisHeroKeys {
    fun avatar(id: String): String = "hero_avatar_${id.trim().lowercase()}"
    fun title(id: String): String = "hero_title_${id.trim().lowercase()}"
    fun image(messageHash: String): String = "hero_img_${messageHash.trim().lowercase()}"
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.relaisSharedAvatar(id: String): Modifier {
    if (id.isBlank() || LocalRelaisPredictiveBackActive.current) return this
    val shared = LocalRelaisSharedTransitionScope.current ?: return this
    val anim = LocalRelaisAnimatedVisibilityScope.current ?: return this
    return with(shared) {
        this@relaisSharedAvatar.sharedElement(
            sharedContentState = rememberSharedContentState(key = RelaisHeroKeys.avatar(id)),
            animatedVisibilityScope = anim,
            boundsTransform = { _, _ ->
                spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy)
            },
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.relaisSharedTitle(id: String): Modifier {
    if (id.isBlank() || LocalRelaisPredictiveBackActive.current) return this
    val shared = LocalRelaisSharedTransitionScope.current ?: return this
    val anim = LocalRelaisAnimatedVisibilityScope.current ?: return this
    return with(shared) {
        this@relaisSharedTitle.sharedBounds(
            sharedContentState = rememberSharedContentState(key = RelaisHeroKeys.title(id)),
            animatedVisibilityScope = anim,
            boundsTransform = { _, _ ->
                spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy)
            },
            resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(),
        )
    }
}
