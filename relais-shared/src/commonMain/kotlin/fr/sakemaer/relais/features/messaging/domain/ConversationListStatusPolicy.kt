package fr.sakemaer.relais.features.messaging.domain

enum class ConversationActiveCallKind {
    NONE,
    VOICE,
    VIDEO,
}

/**
 * Pure domain policy deciding outgoing last-message status visibility and active
 * voice/video call badges for conversation list rows across Android and Desktop.
 */
object ConversationListStatusPolicy {

    fun isVideoCallActive(
        hasHadVideoInSession: Boolean,
        localVideoEnabled: Boolean,
        remoteVideoEnabled: Boolean,
        remoteRequestedVideoOnRing: Boolean,
    ): Boolean = hasHadVideoInSession ||
        localVideoEnabled ||
        remoteVideoEnabled ||
        remoteRequestedVideoOnRing

    fun resolveActiveCallKind(
        conversationId: String,
        isGroup: Boolean,
        isSelfNote: Boolean,
        contactIdentityHash: String,
        callOngoing: Boolean,
        activeCallDestHash: String,
        activeCallPeerIdentityHash: String,
        isVideoCall: Boolean,
    ): ConversationActiveCallKind {
        val matches = ConversationTimelinePolicy.isOngoingCallForConversation(
            conversationId = conversationId,
            isGroup = isGroup,
            isSelfNote = isSelfNote,
            contactIdentityHash = contactIdentityHash,
            callOngoing = callOngoing,
            activeCallDestHash = activeCallDestHash,
            activeCallPeerIdentityHash = activeCallPeerIdentityHash,
        )
        return when {
            !matches -> ConversationActiveCallKind.NONE
            isVideoCall -> ConversationActiveCallKind.VIDEO
            else -> ConversationActiveCallKind.VOICE
        }
    }

    fun shouldShowOutgoingStatusInList(
        hasLastMessage: Boolean,
        isOutgoing: Boolean,
        isSelfNote: Boolean,
        unreadCount: Int,
    ): Boolean = hasLastMessage && isOutgoing && !isSelfNote && unreadCount <= 0
}
