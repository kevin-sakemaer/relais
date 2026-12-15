package fr.sakemaer.relais.desktop.engine

import androidx.compose.ui.graphics.ImageBitmap

internal data class DesktopVideoPlayerState(
    val frame: ImageBitmap? = null,
    val isLoading: Boolean = true,
    val isPlaying: Boolean = false,
    val isEnded: Boolean = false,
    val isMuted: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val errorMessage: String? = null,
)
