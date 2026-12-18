package fr.sakemaer.relais.ui

import android.content.Context
import android.content.Intent
import fr.sakemaer.relais.features.calls.presentation.RelaisCallActivity
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelinePolicy
import fr.sakemaer.relais.service.RelaisNodeService
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.shared.ui.components.SharedConversationCallBannerState
import fr.sakemaer.relais.ui.navigation.RelaisAdaptiveLayoutPolicy

internal fun resolveConversationCallUi(
    context: Context,
    runtime: RelaisRuntimeState.Snapshot,
    conversationId: String,
    isGroup: Boolean,
    isSelfNote: Boolean,
    contactIdentityHash: String,
): Pair<Boolean, SharedConversationCallBannerState?> {
    val callOngoing = RelaisAdaptiveLayoutPolicy.isCallOngoing(runtime.callSnapshot.state)
    val inThisConversation = !RelaisRuntimeState.isSplitLayoutActive &&
        ConversationTimelinePolicy.isOngoingCallForConversation(
            conversationId = conversationId,
            isGroup = isGroup,
            isSelfNote = isSelfNote,
            contactIdentityHash = contactIdentityHash,
            callOngoing = callOngoing,
            activeCallDestHash = runtime.activeCallDestHash,
            activeCallPeerIdentityHash = runtime.callSnapshot.peerIdentityHex,
        )
    if (!inThisConversation) return (!callOngoing) to null

    val vid = runtime.videoCallSnapshot
    val isVideo = vid.hasHadVideoInSession || vid.localVideoEnabled || vid.remoteVideoEnabled
    val banner = SharedConversationCallBannerState(
        callSnapshot = runtime.callSnapshot,
        isVideo = isVideo,
        onReturnToCall = {
            context.startActivity(
                Intent(context, RelaisCallActivity::class.java).apply {
                    putExtra(RelaisCallActivity.EXTRA_CALLER_LABEL, runtime.activeCallLabel)
                    putExtra(RelaisCallActivity.EXTRA_UNKNOWN_CALLER, runtime.activeCallIsUnknown)
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                    )
                },
            )
        },
        onHangup = { RelaisNodeService.sendAction(context, RelaisNodeService.ACTION_HANGUP_CALL) },
    )
    return false to banner
}
