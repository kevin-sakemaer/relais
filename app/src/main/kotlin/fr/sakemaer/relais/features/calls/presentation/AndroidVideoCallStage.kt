package fr.sakemaer.relais.features.calls.presentation

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import fr.sakemaer.relais.R
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot
import fr.sakemaer.relais.reticulum.qr.domain.CameraPreviewGeometry
import fr.sakemaer.relais.reticulum.video.domain.AndroidVideoViewportGeometry
import fr.sakemaer.relais.ui.components.RelaisAvatar

/**
 * Full-bleed remote video [TextureView] stage with rounded local PiP preview,
 * aspect-ratio/rotation Matrix correction, codec/quality badge, and camera flip.
 */
@Composable
fun AndroidVideoCallStage(
    callerLabel: String,
    videoSnapshot: VideoCallSnapshot,
    onAttachRemoteSurface: (Surface?) -> Unit,
    onAttachLocalPreviewSurface: (Surface?) -> Unit,
    onSwitchCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(Unit) {
        onDispose {
            onAttachRemoteSurface(null)
            onAttachLocalPreviewSurface(null)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF101317)),
    ) {
        if (videoSnapshot.remoteVideoEnabled) {
            val remoteW = videoSnapshot.remoteVideoWidth.takeIf { it > 0 } ?: 1280
            val remoteH = videoSnapshot.remoteVideoHeight.takeIf { it > 0 } ?: 720
            val remoteRot = videoSnapshot.remoteRotationDeg
            TextureViewHost(
                defaultBufferWidth = 0,
                defaultBufferHeight = 0,
                transformKey = Triple(remoteW, remoteH, remoteRot),
                onSurfaceChanged = onAttachRemoteSurface,
                applyTransform = { tv -> applyRemoteFitMatrix(tv, remoteW, remoteH, remoteRot) },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                RelaisAvatar(name = callerLabel, size = 96.dp)
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.VideocamOff,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.calls_video_peer_camera_off),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.78f),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val codecLabel = videoSnapshot.negotiatedCodec?.label
            if (codecLabel != null) {
                M3Surface(
                    color = Color.Black.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = "$codecLabel · ${videoSnapshot.activeProfile.shortLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            if (videoSnapshot.isAudioFallbackActive) {
                M3Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.calls_video_audio_fallback),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            } else if (videoSnapshot.videoBlockedReason.isNotEmpty()) {
                M3Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.calls_video_blocked_radio),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        if (videoSnapshot.localVideoEnabled) {
            val localW = videoSnapshot.localVideoWidth.takeIf { it > 0 } ?: 1280
            val localH = videoSnapshot.localVideoHeight.takeIf { it > 0 } ?: 720
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .size(width = 108.dp, height = 148.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black),
            ) {
                TextureViewHost(
                    defaultBufferWidth = localW,
                    defaultBufferHeight = localH,
                    transformKey = localW to localH,
                    onSurfaceChanged = onAttachLocalPreviewSurface,
                    applyTransform = { tv -> applyLocalCenterCropMatrix(tv, localW, localH) },
                    modifier = Modifier.fillMaxSize(),
                )
                IconButton(
                    onClick = onSwitchCamera,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = Color.Black.copy(alpha = 0.45f),
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Cameraswitch,
                        contentDescription = stringResource(R.string.calls_switch_camera),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

private data class AppliedTextureLayout(
    val bufferWidth: Int,
    val bufferHeight: Int,
    val viewWidth: Int,
    val viewHeight: Int,
    val transformKey: Any,
)

@Composable
private fun TextureViewHost(
    defaultBufferWidth: Int,
    defaultBufferHeight: Int,
    transformKey: Any,
    onSurfaceChanged: (Surface?) -> Unit,
    applyTransform: (TextureView) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestApplyTransform by rememberUpdatedState(applyTransform)
    val latestOnSurfaceChanged by rememberUpdatedState(onSurfaceChanged)
    val latestBufW by rememberUpdatedState(defaultBufferWidth)
    val latestBufH by rememberUpdatedState(defaultBufferHeight)
    val latestTransformKey by rememberUpdatedState(transformKey)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            var ownedSurface: Surface? = null
            TextureView(ctx).apply {
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        if (latestBufW > 0 && latestBufH > 0) {
                            st.setDefaultBufferSize(latestBufW, latestBufH)
                        }
                        ownedSurface?.release()
                        val surf = Surface(st)
                        ownedSurface = surf
                        latestOnSurfaceChanged(surf)
                        latestApplyTransform(this@apply)
                        tag = AppliedTextureLayout(latestBufW, latestBufH, width, height, latestTransformKey)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                        latestApplyTransform(this@apply)
                        tag = AppliedTextureLayout(latestBufW, latestBufH, w, h, latestTransformKey)
                    }

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        latestOnSurfaceChanged(null)
                        ownedSurface?.release()
                        ownedSurface = null
                        tag = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        },
        update = { tv ->
            val st = tv.surfaceTexture
            val nextLayout = AppliedTextureLayout(defaultBufferWidth, defaultBufferHeight, tv.width, tv.height, transformKey)
            val prevLayout = tv.tag as? AppliedTextureLayout
            if (prevLayout != nextLayout) {
                if (st != null && defaultBufferWidth > 0 && defaultBufferHeight > 0 &&
                    (prevLayout?.bufferWidth != defaultBufferWidth || prevLayout.bufferHeight != defaultBufferHeight)
                ) {
                    st.setDefaultBufferSize(defaultBufferWidth, defaultBufferHeight)
                }
                applyTransform(tv)
                tv.tag = nextLayout
            }
        },
    )
}

private fun applyRemoteFitMatrix(tv: TextureView, srcW: Int, srcH: Int, rotDeg: Int) {
    val t = AndroidVideoViewportGeometry.computeRemoteFitTransform(tv.width, tv.height, srcW, srcH, rotDeg)
    tv.setTransform(
        Matrix().apply {
            setScale(t.scaleX, t.scaleY, t.pivotX, t.pivotY)
            if (t.rotationDegrees != 0f) postRotate(t.rotationDegrees, t.pivotX, t.pivotY)
        },
    )
}

private fun applyLocalCenterCropMatrix(tv: TextureView, bufW: Int, bufH: Int) {
    val t = CameraPreviewGeometry.computeCenterCropTransform(
        viewWidth = tv.width,
        viewHeight = tv.height,
        bufferWidth = bufW,
        bufferHeight = bufH,
        sensorOrientationDegrees = 90,
        displayRotationDegrees = 0,
    )
    tv.setTransform(
        Matrix().apply {
            setScale(t.scaleX, t.scaleY, t.pivotX, t.pivotY)
            if (t.rotationDegrees != 0f) postRotate(t.rotationDegrees, t.pivotX, t.pivotY)
        },
    )
}
