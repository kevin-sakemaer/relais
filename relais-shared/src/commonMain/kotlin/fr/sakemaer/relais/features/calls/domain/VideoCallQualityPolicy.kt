package fr.sakemaer.relais.features.calls.domain

import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallProfile

enum class VideoQualityMode(val code: String) {
    AUTO("auto"),
    ECO_240P("240p"),
    BALANCED_360P("360p"),
    SHARP_480P("480p"),
    LAN_720P("720p"),
    ;

    companion object {
        val DEFAULT: VideoQualityMode = AUTO
        fun fromCode(raw: String?): VideoQualityMode =
            entries.firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}

enum class VideoBlockReason(val code: String) {
    NONE(""),
    LORA_OR_BLE_LINK("lora_or_ble"),
    SLOW_LINK_METRIC("slow_link"),
    CONGESTION_AUDIO_FALLBACK("audio_fallback"),
    ;
}

data class VideoQualityPlan(
    val requestedMode: VideoQualityMode,
    val profile: VideoCallProfile,
    val videoAllowed: Boolean,
    val blockReason: VideoBlockReason,
)

data class AdaptiveStepResult(
    val profile: VideoCallProfile,
    val audioFallbackActive: Boolean,
    val nextStableWindows: Int,
    val nextCongestedWindows: Int,
)

/**
 * Pure adaptive video bitrate/resolution policy mirroring [MediaQualityPolicy] and
 * targeting 720p on healthy Wi-Fi LAN and 1–2 hop Internet TCP links while reacting smoothly
 * to sustained RTT/loss/TX congestion without premature quality drops.
 */
object VideoCallQualityPolicy {
    const val SETTING_KEY = "video_call_quality_mode"
    const val HIGH_LOSS_PERMILLE = 80
    const val LOW_LOSS_PERMILLE = 15
    const val HIGH_RTT_MS = 600L
    const val LOW_RTT_MS = 250L
    const val STABLE_WINDOWS_FOR_UPGRADE = 5
    const val CONGESTED_WINDOWS_FOR_DOWNGRADE = 2
    const val CONGESTED_WINDOWS_FOR_AUDIO_FALLBACK = 4

    fun resolveInitialPlan(
        mode: VideoQualityMode,
        peerRoute: PeerRouteInfo?,
        onlineInterfaceTypes: Collection<String>,
        linkMtu: Int?,
        linkRttMs: Long?,
    ): VideoQualityPlan {
        val cleanedOnline = onlineInterfaceTypes.filter { it.isNotBlank() }
        val loraOrBleOnly = cleanedOnline.isNotEmpty() && cleanedOnline.all { type ->
            val kind = PeerRouteClassifier.classify(type, type)
            kind == PeerTransportKind.LORA || kind == PeerTransportKind.BLE
        }
        if (loraOrBleOnly ||
            peerRoute?.transportKind == PeerTransportKind.LORA ||
            peerRoute?.transportKind == PeerTransportKind.BLE
        ) {
            return VideoQualityPlan(mode, VideoCallProfile.ECO_240P, videoAllowed = false, VideoBlockReason.LORA_OR_BLE_LINK)
        }
        if (MediaQualityPolicy.isSlowLinkMetric(peerRoute?.transportKind, linkMtu, linkRttMs)) {
            return VideoQualityPlan(mode, VideoCallProfile.ECO_240P, videoAllowed = false, VideoBlockReason.SLOW_LINK_METRIC)
        }

        val manual = when (mode) {
            VideoQualityMode.ECO_240P -> VideoCallProfile.ECO_240P
            VideoQualityMode.BALANCED_360P -> VideoCallProfile.BALANCED_360P
            VideoQualityMode.SHARP_480P -> VideoCallProfile.SHARP_480P
            VideoQualityMode.LAN_720P -> VideoCallProfile.LAN_720P
            VideoQualityMode.AUTO -> null
        }
        if (manual != null) {
            return VideoQualityPlan(mode, manual, videoAllowed = true, VideoBlockReason.NONE)
        }

        val autoProfile = resolveAutoProfile(peerRoute, cleanedOnline, linkMtu, linkRttMs)
        return VideoQualityPlan(mode, autoProfile, videoAllowed = true, VideoBlockReason.NONE)
    }

    private fun resolveAutoProfile(
        peerRoute: PeerRouteInfo?,
        onlineInterfaceTypes: List<String>,
        linkMtu: Int?,
        linkRttMs: Long?,
    ): VideoCallProfile {
        val isLan = peerRoute?.transportKind == PeerTransportKind.LOCAL && peerRoute.hops <= 2
        if (isLan && (linkRttMs == null || linkRttMs < 200L)) {
            return VideoCallProfile.LAN_720P
        }
        val isFastInternet = peerRoute?.transportKind == PeerTransportKind.INTERNET &&
            peerRoute.hops <= 2 &&
            (linkMtu == null || linkMtu > 500) &&
            (linkRttMs == null || linkRttMs < 250L)
        if (isFastInternet) {
            return VideoCallProfile.LAN_720P
        }
        val hasHighSpeedInterface = onlineInterfaceTypes.any {
            val k = PeerRouteClassifier.classify(it, it)
            k == PeerTransportKind.LOCAL || k == PeerTransportKind.INTERNET
        }
        if (peerRoute == null && hasHighSpeedInterface && (linkRttMs == null || linkRttMs < 200L)) {
            return VideoCallProfile.LAN_720P
        }
        val mtu = linkMtu ?: 0
        val rtt = linkRttMs ?: 250L
        return when {
            rtt >= HIGH_RTT_MS -> VideoCallProfile.ECO_240P
            rtt >= 400L || (mtu in 1..1_000 && rtt >= 250L) -> VideoCallProfile.BALANCED_360P
            else -> VideoCallProfile.SHARP_480P
        }
    }

    fun stepAdaptivePlan(
        mode: VideoQualityMode,
        currentProfile: VideoCallProfile,
        lossPermille: Int,
        rttMs: Long,
        txCongested: Boolean,
        consecutiveStableWindows: Int,
        consecutiveCongestedWindows: Int,
    ): AdaptiveStepResult {
        if (mode != VideoQualityMode.AUTO) {
            return AdaptiveStepResult(currentProfile, audioFallbackActive = false, nextStableWindows = 0, nextCongestedWindows = 0)
        }
        val congested = txCongested || lossPermille >= HIGH_LOSS_PERMILLE || rttMs >= HIGH_RTT_MS
        if (congested) {
            val nextCong = consecutiveCongestedWindows + 1
            if (currentProfile == VideoCallProfile.ECO_240P) {
                return AdaptiveStepResult(
                    VideoCallProfile.ECO_240P,
                    audioFallbackActive = nextCong >= CONGESTED_WINDOWS_FOR_AUDIO_FALLBACK,
                    nextStableWindows = 0,
                    nextCongestedWindows = nextCong,
                )
            }
            if (nextCong < CONGESTED_WINDOWS_FOR_DOWNGRADE) {
                return AdaptiveStepResult(currentProfile, audioFallbackActive = false, nextStableWindows = 0, nextCongestedWindows = nextCong)
            }
            val downgraded = when (currentProfile) {
                VideoCallProfile.LAN_720P -> VideoCallProfile.SHARP_480P
                VideoCallProfile.SHARP_480P -> VideoCallProfile.BALANCED_360P
                else -> VideoCallProfile.ECO_240P
            }
            return AdaptiveStepResult(downgraded, audioFallbackActive = false, nextStableWindows = 0, nextCongestedWindows = 0)
        }
        val healthy = lossPermille < LOW_LOSS_PERMILLE && rttMs < LOW_RTT_MS
        if (!healthy) {
            return AdaptiveStepResult(currentProfile, false, nextStableWindows = 0, nextCongestedWindows = 0)
        }
        val nextStable = consecutiveStableWindows + 1
        if (nextStable < STABLE_WINDOWS_FOR_UPGRADE) {
            return AdaptiveStepResult(currentProfile, false, nextStableWindows = nextStable, nextCongestedWindows = 0)
        }
        val upgraded = when (currentProfile) {
            VideoCallProfile.ECO_240P -> VideoCallProfile.BALANCED_360P
            VideoCallProfile.BALANCED_360P -> VideoCallProfile.SHARP_480P
            VideoCallProfile.SHARP_480P -> VideoCallProfile.LAN_720P
            VideoCallProfile.LAN_720P -> VideoCallProfile.LAN_720P
        }
        return AdaptiveStepResult(upgraded, false, nextStableWindows = 0, nextCongestedWindows = 0)
    }
}
