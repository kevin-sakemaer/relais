package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.shared.core.SharedAnnounce
import fr.sakemaer.relais.shared.core.SharedAppSettings
import fr.sakemaer.relais.shared.core.SharedCallRecord
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedConversationItem
import fr.sakemaer.relais.shared.core.SharedGroup
import fr.sakemaer.relais.shared.core.SharedGroupMember
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageRequest
import fr.sakemaer.relais.shared.core.SharedNomadBookmark
import fr.sakemaer.relais.shared.core.SharedRuntimeSnapshot
import fr.sakemaer.relais.shared.core.SharedTelemetryOverview
import fr.sakemaer.relais.shared.core.SharedTypingSummary
import fr.sakemaer.relais.shared.ui.shell.SharedNavState

data class DesktopUiState(
    val runtime: SharedRuntimeSnapshot = SharedRuntimeSnapshot(),
    val settings: SharedAppSettings = SharedAppSettings(),
    val navState: SharedNavState = SharedNavState(),
    val showCallInDetail: Boolean = false,
    val chats: List<SharedConversationItem> = emptyList(),
    val archivedChats: List<SharedConversationItem> = emptyList(),
    val pendingRequests: List<SharedMessageRequest> = emptyList(),
    val pendingGroupInvites: List<SharedGroup> = emptyList(),
    val calls: List<SharedCallRecord> = emptyList(),
    val missedCallsCount: Int = 0,
    val trustedContacts: List<SharedContact> = emptyList(),
    val pendingContacts: List<SharedContact> = emptyList(),
    val blockedContacts: List<SharedContact> = emptyList(),
    val activeConversationId: String? = null,
    val activeMessages: List<SharedMessage> = emptyList(),
    val activeGroupMembers: List<SharedGroupMember> = emptyList(),
    val activeTypingSummary: SharedTypingSummary? = null,
    val activePeerRoute: PeerRouteInfo? = null,
    val activeMediaProfile: EffectiveMediaProfile = MediaQualityPolicy.resolveProfile(MediaQualityMode.AUTO, null, emptyList()),
    val interfaces: List<SharedInterfaceConfig> = emptyList(),
    val announces: List<SharedAnnounce> = emptyList(),
    val propagationAnnounces: List<SharedAnnounce> = emptyList(),
    val nomadBookmarks: List<SharedNomadBookmark> = emptyList(),
    val nomadMarkup: String = "",
    val telemetryDialog: SharedTelemetryOverview? = null,
    val lightboxMessage: SharedMessage? = null,
    val playingMessageHash: String? = null,
    val isRecordingVoice: Boolean = false,
    val uploadProgressByMessage: Map<String, Float?> = emptyMap(),
    val draftsByConversation: Map<String, String> = emptyMap(),
    val replyTargetsByConversation: Map<String, SharedMessage> = emptyMap(),
    val pendingAttachmentsByConversation: Map<String, DesktopPendingAttachment> = emptyMap(),
    val preparingMediaConversations: Set<String> = emptySet(),
    val toastMessage: String? = null,
) {
    fun withDraft(convId: String, text: String): DesktopUiState {
        val key = convId.lowercase()
        val next = draftsByConversation.toMutableMap()
        if (text.isEmpty()) next.remove(key) else next[key] = text
        return copy(draftsByConversation = next)
    }

    fun withReplyTarget(convId: String, target: SharedMessage?): DesktopUiState {
        val key = convId.lowercase()
        val next = replyTargetsByConversation.toMutableMap()
        if (target == null) next.remove(key) else next[key] = target
        return copy(replyTargetsByConversation = next)
    }

    fun withPendingAttachment(convId: String, attachment: DesktopPendingAttachment?): DesktopUiState {
        val key = convId.lowercase()
        val next = pendingAttachmentsByConversation.toMutableMap()
        if (attachment == null) next.remove(key) else next[key] = attachment
        return copy(pendingAttachmentsByConversation = next)
    }

    fun withPreparingMedia(convId: String, preparing: Boolean): DesktopUiState {
        val key = convId.lowercase()
        val next = if (preparing) preparingMediaConversations + key else preparingMediaConversations - key
        return copy(preparingMediaConversations = next)
    }
}
