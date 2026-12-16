package fr.sakemaer.relais.features.media.domain

import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind

enum class MediaQualityMode(val code: String) {
    AUTO("auto"),
    HIGH_ORIGINAL("high"),
    COMPACT_720P("compact"),
    LOW_LORA("low_lora"),
    ;

    companion object {
        val DEFAULT: MediaQualityMode = AUTO

        fun fromCode(raw: String?): MediaQualityMode =
            entries.firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}

enum class MediaQualityTier {
    ULTRA_4K,
    HD_1080P,
    COMPACT_720P,
    LOW_LORA,
}

enum class MediaResolutionReason {
    MANUAL_HIGH,
    MANUAL_COMPACT,
    MANUAL_LORA,
    SELF_NOTE_LOCAL,
    AUTO_LAN_FAST,
    AUTO_TCP_FAST_LINK,
    AUTO_TCP_COLD_DEFAULT,
    AUTO_TCP_MULTI_HOP,
    AUTO_BLE_DEFAULT,
    AUTO_HIGH_LATENCY_720P,
    AUTO_DIRECT_LORA_ROUTE,
    AUTO_LORA_ONLY_ONLINE,
    AUTO_SLOW_LINK_HEURISTIC,
}

enum class MediaFallbackReason {
    NONE,
    DIRECT_LORA_ROUTE,
    LORA_ONLY_ONLINE,
    SLOW_LINK_HEURISTIC,
    MANUAL_LORA_MODE,
}

data class EffectiveMediaProfile(
    val requestedMode: MediaQualityMode,
    val effectiveMode: MediaQualityMode,
    val tier: MediaQualityTier,
    val imageMaxDimPx: Int,
    val imageJpegQuality: Int,
    val videoEnabled: Boolean,
    val videoMaxHeight: Int,
    val videoBitrateBps: Int,
    val videoFastPathMaxBytes: Long,
    val videoMaxBytes: Long,
    val maxFileBytes: Long,
    val fallbackReason: MediaFallbackReason,
    val resolutionReason: MediaResolutionReason,
    val observedRoute: PeerRouteInfo? = null,
    val observedMtu: Int? = null,
    val observedRttMs: Long? = null,
) {
    val isLoraConstrained: Boolean get() = !videoEnabled
}

object MediaQualityPolicy {
    const val SETTING_KEY = "media_quality_mode"
    const val LORA_MAX_FILE_BYTES = 64L * 1024L
    const val STANDARD_MAX_FILE_BYTES = 100L * 1024L * 1024L
    const val HIGH_VIDEO_MAX_BYTES = 100L * 1024L * 1024L
    const val COMPACT_VIDEO_MAX_BYTES = 64L * 1024L * 1024L
    const val FAST_LINK_RTT_MS_MAX = 500L
    const val HIGH_LATENCY_RTT_MS_THRESHOLD = 800L
    const val SLOW_LINK_MTU_THRESHOLD = 500
    const val SLOW_LINK_RTT_MS_THRESHOLD = 1_500L

    fun isLoraInterfaceType(type: String?, id: String? = null): Boolean =
        PeerRouteClassifier.classify(type, id) == PeerTransportKind.LORA

    fun canEnableLoraInterface(mode: MediaQualityMode): Boolean =
        mode != MediaQualityMode.HIGH_ORIGINAL

    fun requiresDisablingLoraForMode(mode: MediaQualityMode, hasEnabledLoraInterface: Boolean): Boolean =
        mode == MediaQualityMode.HIGH_ORIGINAL && hasEnabledLoraInterface

    fun isSlowLinkMetric(
        routeTransport: PeerTransportKind?,
        lastLinkMtu: Int?,
        lastLinkRttMs: Long?,
    ): Boolean {
        if (routeTransport == PeerTransportKind.LOCAL) return false
        if (lastLinkMtu == null || lastLinkRttMs == null) return false
        return lastLinkMtu <= SLOW_LINK_MTU_THRESHOLD && lastLinkRttMs >= SLOW_LINK_RTT_MS_THRESHOLD
    }

    fun resolveProfile(
        mode: MediaQualityMode,
        peerRoute: PeerRouteInfo?,
        onlineInterfaceTypes: Collection<String>,
        lastLinkMtu: Int? = null,
        lastLinkRttMs: Long? = null,
        isSelfNote: Boolean = false,
    ): EffectiveMediaProfile {
        val cleanedOnline = onlineInterfaceTypes.filter { it.isNotBlank() }
        val loraOnlyOnline = cleanedOnline.isNotEmpty() && cleanedOnline.all { isLoraInterfaceType(it, it) }
        val (tier, reason) = when (mode) {
            MediaQualityMode.HIGH_ORIGINAL -> MediaQualityTier.ULTRA_4K to MediaResolutionReason.MANUAL_HIGH
            MediaQualityMode.COMPACT_720P -> MediaQualityTier.COMPACT_720P to MediaResolutionReason.MANUAL_COMPACT
            MediaQualityMode.LOW_LORA -> MediaQualityTier.LOW_LORA to MediaResolutionReason.MANUAL_LORA
            MediaQualityMode.AUTO -> resolveAutoTier(peerRoute, loraOnlyOnline, lastLinkMtu, lastLinkRttMs, isSelfNote)
        }
        val fallbackReason = when (reason) {
            MediaResolutionReason.AUTO_DIRECT_LORA_ROUTE -> MediaFallbackReason.DIRECT_LORA_ROUTE
            MediaResolutionReason.AUTO_LORA_ONLY_ONLINE -> MediaFallbackReason.LORA_ONLY_ONLINE
            MediaResolutionReason.AUTO_SLOW_LINK_HEURISTIC -> MediaFallbackReason.SLOW_LINK_HEURISTIC
            MediaResolutionReason.MANUAL_LORA -> MediaFallbackReason.MANUAL_LORA_MODE
            else -> MediaFallbackReason.NONE
        }
        return buildProfile(mode, tier, fallbackReason, reason, peerRoute, lastLinkMtu, lastLinkRttMs)
    }

    private fun resolveAutoTier(
        peerRoute: PeerRouteInfo?,
        loraOnlyOnline: Boolean,
        lastLinkMtu: Int?,
        lastLinkRttMs: Long?,
        isSelfNote: Boolean,
    ): Pair<MediaQualityTier, MediaResolutionReason> {
        if (isSelfNote) return MediaQualityTier.ULTRA_4K to MediaResolutionReason.SELF_NOTE_LOCAL
        if (peerRoute?.transportKind == PeerTransportKind.LORA) {
            return MediaQualityTier.LOW_LORA to MediaResolutionReason.AUTO_DIRECT_LORA_ROUTE
        }
        if (loraOnlyOnline) return MediaQualityTier.LOW_LORA to MediaResolutionReason.AUTO_LORA_ONLY_ONLINE
        if (isSlowLinkMetric(peerRoute?.transportKind, lastLinkMtu, lastLinkRttMs)) {
            return MediaQualityTier.LOW_LORA to MediaResolutionReason.AUTO_SLOW_LINK_HEURISTIC
        }
        if (lastLinkRttMs != null && lastLinkRttMs > HIGH_LATENCY_RTT_MS_THRESHOLD) {
            return MediaQualityTier.COMPACT_720P to MediaResolutionReason.AUTO_HIGH_LATENCY_720P
        }
        val transport = peerRoute?.transportKind
        val hops = peerRoute?.hops ?: 0
        if (transport == PeerTransportKind.LOCAL && hops <= 2) {
            val fastLan = (lastLinkMtu == null || lastLinkMtu > SLOW_LINK_MTU_THRESHOLD) &&
                (lastLinkRttMs == null || lastLinkRttMs <= FAST_LINK_RTT_MS_MAX)
            if (fastLan) return MediaQualityTier.ULTRA_4K to MediaResolutionReason.AUTO_LAN_FAST
        }
        if (transport == PeerTransportKind.INTERNET && hops <= 2 &&
            lastLinkMtu != null && lastLinkRttMs != null &&
            lastLinkMtu > SLOW_LINK_MTU_THRESHOLD && lastLinkRttMs <= FAST_LINK_RTT_MS_MAX
        ) {
            return MediaQualityTier.ULTRA_4K to MediaResolutionReason.AUTO_TCP_FAST_LINK
        }
        if (transport == PeerTransportKind.BLE) {
            return MediaQualityTier.HD_1080P to MediaResolutionReason.AUTO_BLE_DEFAULT
        }
        if (peerRoute != null && hops > 2) {
            return MediaQualityTier.HD_1080P to MediaResolutionReason.AUTO_TCP_MULTI_HOP
        }
        return MediaQualityTier.HD_1080P to MediaResolutionReason.AUTO_TCP_COLD_DEFAULT
    }

    private fun buildProfile(
        requestedMode: MediaQualityMode,
        tier: MediaQualityTier,
        fallbackReason: MediaFallbackReason,
        reason: MediaResolutionReason,
        route: PeerRouteInfo?,
        mtu: Int?,
        rttMs: Long?,
    ): EffectiveMediaProfile = when (tier) {
        MediaQualityTier.ULTRA_4K -> EffectiveMediaProfile(
            requestedMode, MediaQualityMode.HIGH_ORIGINAL, tier,
            imageMaxDimPx = 4096, imageJpegQuality = 92, videoEnabled = true,
            videoMaxHeight = 2160, videoBitrateBps = 10_000_000,
            videoFastPathMaxBytes = 64L * 1024L * 1024L, videoMaxBytes = HIGH_VIDEO_MAX_BYTES,
            maxFileBytes = STANDARD_MAX_FILE_BYTES, fallbackReason = fallbackReason,
            resolutionReason = reason, observedRoute = route, observedMtu = mtu, observedRttMs = rttMs,
        )
        MediaQualityTier.HD_1080P -> EffectiveMediaProfile(
            requestedMode, MediaQualityMode.AUTO, tier,
            imageMaxDimPx = 2560, imageJpegQuality = 90, videoEnabled = true,
            videoMaxHeight = 1080, videoBitrateBps = 6_000_000,
            videoFastPathMaxBytes = 48L * 1024L * 1024L, videoMaxBytes = HIGH_VIDEO_MAX_BYTES,
            maxFileBytes = STANDARD_MAX_FILE_BYTES, fallbackReason = fallbackReason,
            resolutionReason = reason, observedRoute = route, observedMtu = mtu, observedRttMs = rttMs,
        )
        MediaQualityTier.COMPACT_720P -> EffectiveMediaProfile(
            requestedMode, MediaQualityMode.COMPACT_720P, tier,
            imageMaxDimPx = 1600, imageJpegQuality = 82, videoEnabled = true,
            videoMaxHeight = 720, videoBitrateBps = 2_500_000,
            videoFastPathMaxBytes = 12L * 1024L * 1024L, videoMaxBytes = COMPACT_VIDEO_MAX_BYTES,
            maxFileBytes = STANDARD_MAX_FILE_BYTES, fallbackReason = fallbackReason,
            resolutionReason = reason, observedRoute = route, observedMtu = mtu, observedRttMs = rttMs,
        )
        MediaQualityTier.LOW_LORA -> EffectiveMediaProfile(
            requestedMode, MediaQualityMode.LOW_LORA, tier,
            imageMaxDimPx = 640, imageJpegQuality = 45, videoEnabled = false,
            videoMaxHeight = 0, videoBitrateBps = 0,
            videoFastPathMaxBytes = 0L, videoMaxBytes = 0L,
            maxFileBytes = LORA_MAX_FILE_BYTES, fallbackReason = fallbackReason,
            resolutionReason = reason, observedRoute = route, observedMtu = mtu, observedRttMs = rttMs,
        )
    }

    fun resolveHighestGroupProfile(
        mode: MediaQualityMode,
        memberProfiles: List<EffectiveMediaProfile>,
        onlineInterfaceTypes: Collection<String>,
    ): EffectiveMediaProfile =
        memberProfiles.minByOrNull { it.tier.ordinal } ?: resolveProfile(mode, null, onlineInterfaceTypes)

    fun shouldDeferTargetOnLora(
        kindName: String,
        sizeBytes: Long,
        targetProfile: EffectiveMediaProfile,
    ): Boolean = targetProfile.isLoraConstrained &&
        (kindName == "VIDEO" || (kindName == "FILE" && sizeBytes > targetProfile.maxFileBytes))

    fun resolveVideoTargetHeight(
        profile: EffectiveMediaProfile,
        sourceHeightPx: Int,
        durationMs: Long,
    ): Int {
        if (!profile.videoEnabled) return 0
        val cap = if (sourceHeightPx > 0) minOf(profile.videoMaxHeight, sourceHeightPx) else profile.videoMaxHeight
        return if (profile.tier == MediaQualityTier.COMPACT_720P && durationMs > 120_000L) {
            minOf(cap, 480)
        } else {
            cap
        }
    }
}
