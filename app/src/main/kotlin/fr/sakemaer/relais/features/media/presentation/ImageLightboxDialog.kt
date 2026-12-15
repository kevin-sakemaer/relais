package fr.sakemaer.relais.features.media.presentation

import android.graphics.Bitmap
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.ui.navigation.RelaisHeroKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalSharedTransitionApi::class)
data class RelaisImageHeroContext(
    val sharedScope: SharedTransitionScope,
    val activeMessageHash: String?,
)

val LocalRelaisImageHeroContext = compositionLocalOf<RelaisImageHeroContext?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun RelaisHeroImageThumbnail(
    messageHash: String,
    clipShape: Shape,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val heroCtx = LocalRelaisImageHeroContext.current
    if (heroCtx == null || messageHash.isBlank()) {
        Box(modifier = modifier) { content() }
        return
    }
    AnimatedVisibility(
        visible = heroCtx.activeMessageHash != messageHash,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(120)),
        modifier = modifier,
    ) {
        with(heroCtx.sharedScope) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .sharedBounds(
                        sharedContentState = rememberSharedContentState(key = RelaisHeroKeys.image(messageHash)),
                        animatedVisibilityScope = this@AnimatedVisibility,
                        boundsTransform = { _, _ ->
                            spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy)
                        },
                        clipInOverlayDuringTransition = OverlayClip(clipShape),
                    ),
            ) {
                content()
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun RelaisImageLightboxHost(
    activeMessage: MessageModel?,
    attachmentReader: AttachmentContentReader,
    onSaveToDevice: (MessageModel) -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    var lastDisplayed by remember { mutableStateOf<MessageModel?>(null) }
    if (activeMessage != null) lastDisplayed = activeMessage

    val dragProgressAnim = remember { Animatable(0f) }
    var isBackDragging by remember { mutableStateOf(false) }

    PredictiveBackHandler(enabled = activeMessage != null) { progressFlow ->
        isBackDragging = true
        try {
            progressFlow.collect { event ->
                dragProgressAnim.snapTo(event.progress)
            }
            onDismiss()
        } catch (_: CancellationException) {
            dragProgressAnim.animateTo(
                0f,
                spring(stiffness = Spring.StiffnessMedium, dampingRatio = Spring.DampingRatioNoBouncy),
            )
        } finally {
            isBackDragging = false
            dragProgressAnim.snapTo(0f)
        }
    }

    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalRelaisImageHeroContext provides RelaisImageHeroContext(this, activeMessage?.messageHash)) {
            Box(modifier = Modifier.fillMaxSize()) {
                content()
                AnimatedVisibility(
                    visible = activeMessage != null,
                    enter = fadeIn(tween(200)),
                    exit = fadeOut(tween(180)),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    val msg = activeMessage ?: lastDisplayed ?: return@AnimatedVisibility
                    val drag = if (isBackDragging) dragProgressAnim.value.coerceIn(0f, 1f) else 0f
                    val sharedImageModifier = if (!isBackDragging && msg.messageHash.isNotBlank()) {
                        with(this@SharedTransitionLayout) {
                            Modifier.sharedBounds(
                                sharedContentState = rememberSharedContentState(key = RelaisHeroKeys.image(msg.messageHash)),
                                animatedVisibilityScope = this@AnimatedVisibility,
                                boundsTransform = { _, _ ->
                                    spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy)
                                },
                            )
                        }
                    } else {
                        Modifier
                    }
                    ImageLightboxContent(
                        attachmentPath = msg.attachmentPath,
                        attachmentReader = attachmentReader,
                        scrimAlpha = 1f - 0.65f * drag,
                        dragScale = 1f - 0.16f * drag,
                        dragCornerDp = 24f * drag,
                        imageHeroModifier = sharedImageModifier,
                        onSaveToDevice = { onSaveToDevice(msg) },
                        onDismiss = onDismiss,
                    )
                }
            }
        }
    }
}

@Composable
fun ImageLightboxDialog(
    attachmentPath: String,
    attachmentReader: AttachmentContentReader,
    onSaveToDevice: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        ImageLightboxContent(
            attachmentPath = attachmentPath,
            attachmentReader = attachmentReader,
            scrimAlpha = 1f,
            dragScale = 1f,
            dragCornerDp = 0f,
            imageHeroModifier = Modifier,
            onSaveToDevice = onSaveToDevice,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun ImageLightboxContent(
    attachmentPath: String,
    attachmentReader: AttachmentContentReader,
    scrimAlpha: Float,
    dragScale: Float,
    dragCornerDp: Float,
    imageHeroModifier: Modifier,
    onSaveToDevice: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cachedPreview = remember(attachmentPath) { MediaThumbnailCache.getImage(attachmentPath) }
    ForceLightSystemBarIconsEffect(active = true)
    val bitmap by produceState<Bitmap?>(initialValue = cachedPreview, key1 = attachmentPath) {
        val decoded = withContext(Dispatchers.IO) {
            val bytes = attachmentReader.readBytes(attachmentPath) ?: return@withContext null
            decodeScaledImageBitmap(bytes, maxDimPx = 2048)
        }
        if (decoded != null) value = decoded
    }

    var scale by remember(attachmentPath) { mutableFloatStateOf(1f) }
    var offsetX by remember(attachmentPath) { mutableFloatStateOf(0f) }
    var offsetY by remember(attachmentPath) { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .pointerInput(attachmentPath) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            scale = 2.5f
                        }
                    },
                )
            }
            .pointerInput(attachmentPath) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 4f)
                    if (scale > 1f) {
                        offsetX += pan.x
                        offsetY += pan.y
                    } else {
                        offsetX = 0f
                        offsetY = 0f
                    }
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
                .padding(top = 56.dp, bottom = 12.dp)
                .graphicsLayer {
                    scaleX = dragScale
                    scaleY = dragScale
                    if (dragCornerDp > 0f) {
                        shape = RoundedCornerShape(dragCornerDp.dp)
                        clip = true
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            bitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = imageHeroModifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY,
                        ),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(12.dp),
        ) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White.copy(alpha = scrimAlpha))
            }
            Box(modifier = Modifier.weight(1f))
            IconButton(onClick = onSaveToDevice) {
                Icon(Icons.Default.Download, contentDescription = stringResource(R.string.action_save), tint = Color.White.copy(alpha = scrimAlpha))
            }
        }
    }
}
