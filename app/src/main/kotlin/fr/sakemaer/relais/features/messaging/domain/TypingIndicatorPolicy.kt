package fr.sakemaer.relais.features.messaging.domain

import fr.sakemaer.relais.features.messaging.domain.model.ConversationTypingSummary
import fr.sakemaer.relais.features.messaging.domain.model.GroupTypingCandidate
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind

/**
 * Pure Kotlin policy governing transport-aware typing indicators (enabled over LAN/TCP,
 * suppressed over low-bandwidth links like LoRa/BLE), send throttling, small-group caps,
 * and UI summary formatting.
 */
object TypingIndicatorPolicy {

    const val SEND_THROTTLE_MS = 4_000L
    const val DEFAULT_DISPLAY_TTL_MS = 6_500L
    const val MAX_GROUP_MEMBERS_FOR_TYPING = 8

    fun isTransportEligible(route: PeerRouteInfo?): Boolean =
        route != null && (route.transportKind == PeerTransportKind.LOCAL || route.transportKind == PeerTransportKind.INTERNET)

    fun canSendToDirectPeer(
        typingEnabled: Boolean,
        isSelfNote: Boolean,
        peerSupportsTyping: Boolean,
        route: PeerRouteInfo?,
    ): Boolean = typingEnabled && !isSelfNote && peerSupportsTyping && isTransportEligible(route)

    fun filterEligibleGroupTargets(
        typingEnabled: Boolean,
        totalActivePeerCount: Int,
        candidates: List<GroupTypingCandidate>,
    ): List<String> {
        if (!typingEnabled || totalActivePeerCount <= 0 || totalActivePeerCount > MAX_GROUP_MEMBERS_FOR_TYPING) {
            return emptyList()
        }
        return candidates.asSequence()
            .filter { it.supportsTyping && isTransportEligible(it.route) }
            .map { it.destHash.trim().lowercase() }
            .distinct()
            .toList()
    }

    fun shouldTransmitActivity(
        activity: TypingKind?,
        lastSentKind: TypingKind?,
        lastSentAtMs: Long,
        nowMs: Long,
    ): Boolean = if (activity == null) {
        lastSentKind != null
    } else {
        lastSentKind != activity || (nowMs - lastSentAtMs) >= SEND_THROTTLE_MS
    }

    fun summarizeActiveTypers(
        active: List<PeerTypingState>,
        isGroup: Boolean,
        nameResolver: (String) -> String,
    ): ConversationTypingSummary? {
        if (active.isEmpty()) return null
        val unique = active
            .sortedBy { it.senderDestHash.lowercase() }
            .distinctBy { it.senderDestHash.lowercase() }
        val allVoice = unique.all { it.kind == TypingKind.VOICE }
        if (!isGroup) {
            return ConversationTypingSummary(
                activeCount = 1,
                primaryName = null,
                secondaryName = null,
                allVoice = allVoice,
            )
        }
        return when (unique.size) {
            1 -> ConversationTypingSummary(
                activeCount = 1,
                primaryName = nameResolver(unique[0].senderDestHash),
                secondaryName = null,
                allVoice = allVoice,
            )
            2 -> ConversationTypingSummary(
                activeCount = 2,
                primaryName = nameResolver(unique[0].senderDestHash),
                secondaryName = nameResolver(unique[1].senderDestHash),
                allVoice = allVoice,
            )
            else -> ConversationTypingSummary(
                activeCount = unique.size,
                primaryName = null,
                secondaryName = null,
                allVoice = allVoice,
            )
        }
    }
}
