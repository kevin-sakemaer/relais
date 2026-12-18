package fr.sakemaer.relais.shared.core

import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.messaging.domain.ConversationActiveCallKind
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import java.io.File

object SharedConstants {
    const val SELF_NOTE_ID = SelfNoteConversation.CONVERSATION_ID
    const val APP_VERSION = RelaisBuildVersion.VERSION_NAME
}

enum class SharedConnectivityBadge {
    CONNECTED,
    LOCAL_ONLY,
    OFFLINE,
    CONNECTING,
}

enum class SharedMessageKind {
    TEXT,
    IMAGE,
    FILE,
    AUDIO,
    VIDEO,
    LOCATION,
    CONTACT_CARD,
}

enum class SharedDeliveryState {
    SENDING,
    SENT,
    DELIVERED,
    FAILED,
}

enum class SharedTypingActivity {
    TEXT,
    VOICE,
}

data class SharedContact(
    val destHash: String,
    val displayName: String,
    val identityHash: String = "",
    val publicKeyHex: String = "",
    val isBlocked: Boolean = false,
    val isTrusted: Boolean = true,
    val announcedName: String = "",
    val customName: String = "",
    val supportsReadReceipts: Boolean = false,
    val capabilitiesMask: Int = 0,
)

data class SharedGroup(
    val groupId: String,
    val name: String,
    val membershipState: String = "ACTIVE",
    val invitedByHash: String = "",
)

data class SharedGroupMember(
    val groupId: String,
    val memberDestHash: String,
    val displayName: String,
    val publicKeyHex: String = "",
)

data class SharedReaction(
    val senderHash: String,
    val emoji: String,
    val timestampMs: Long,
)

data class SharedMessage(
    val messageHash: String,
    val conversationId: String,
    val isGroup: Boolean,
    val senderDestHash: String,
    val outgoing: Boolean,
    val body: String,
    val kind: SharedMessageKind,
    val deliveryState: SharedDeliveryState,
    val attachmentPath: String = "",
    val attachmentMime: String = "",
    val attachmentName: String = "",
    val attachmentSizeBytes: Long = 0L,
    val mediaDurationMs: Long = 0L,
    val metadataJson: String = "",
    val replyToHash: String = "",
    val replyQuote: String = "",
    val timestampMs: Long,
    val deliveredAtMs: Long = 0L,
    val peerReadAtMs: Long = 0L,
    val readAtMs: Long = 0L,
    val reactions: List<SharedReaction> = emptyList(),
)

data class SharedTypingSummary(
    val primaryActivity: SharedTypingActivity,
    val activeSenderNames: List<String>,
)

data class SharedConversationItem(
    val id: String,
    val title: String,
    val isGroup: Boolean,
    val lastMessage: SharedMessage?,
    val unreadCount: Int,
    val sortTimestampMs: Long,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isMuted: Boolean = false,
    val isSharingLiveLocation: Boolean = false,
    val isSelfNote: Boolean = false,
    val typingSummary: SharedTypingSummary? = null,
    val activeCallKind: ConversationActiveCallKind = ConversationActiveCallKind.NONE,
)

data class SharedMessageRequest(
    val contact: SharedContact,
    val previewText: String,
    val hadHiddenMedia: Boolean,
)

data class SharedCallRecord(
    val id: Long,
    val peerDestHash: String,
    val peerIdentityHash: String,
    val contactLabel: String,
    val direction: String,
    val startedAtMs: Long,
    val durationSec: Int,
    val statusReason: String,
    val isRead: Boolean,
    val hasVideo: Boolean = false,
)

data class SharedInterfaceConfig(
    val id: String,
    val type: String,
    val name: String,
    val enabled: Boolean,
    val host: String = "",
    val port: Int = 4242,
    val groupId: String = "reticulum",
    val ifacNetName: String = "",
    val ifacPassphrase: String = "",
    val isOnline: Boolean = false,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val statusWarning: String? = null,
)

data class SharedAnnounce(
    val destHash: String,
    val identityHash: String,
    val publicKeyHex: String,
    val displayName: String,
    val aspect: String,
    val hops: Int,
    val viaInterface: String,
    val lastSeenMs: Long,
)

data class SharedTelemetryOverview(
    val contactDestHash: String,
    val contactName: String,
    val overview: ContactTelemetryOverview,
)

typealias SharedPrivacySettings = PrivacySettings

data class SharedAppSettings(
    val displayName: String = "",
    val themeModeCode: String = "system",
    val dynamicColors: Boolean = false,
    val defaultCallProfile: LxstCallProfile = LxstCallProfile.DEFAULT,
    val mediaQualityMode: fr.sakemaer.relais.features.media.domain.MediaQualityMode =
        fr.sakemaer.relais.features.media.domain.MediaQualityMode.AUTO,
    val propagationMode: String = "auto",
    val selectedPropagationNodeHex: String = "",
    val privacy: SharedPrivacySettings = SharedPrivacySettings(),
)

data class SharedNomadBookmark(
    val nodeHash: String,
    val path: String,
    val title: String,
)

data class SharedRuntimeSnapshot(
    val nodeRunning: Boolean = false,
    val onboardingDone: Boolean = false,
    val displayName: String = "",
    val identityHashHex: String = "",
    val lxmfDestHex: String = "",
    val publicKeyHex: String = "",
    val connectivityBadge: SharedConnectivityBadge = SharedConnectivityBadge.OFFLINE,
    val onlineInterfaces: List<String> = emptyList(),
    val pendingQueueCount: Int = 0,
    val inboundMessageSeq: Long = 0L,
    val activePropagationNodeHex: String = "",
    val isSyncingPropagation: Boolean = false,
    val lastSyncSummary: String = "",
    val callSnapshot: LxstCallEngine.CallSnapshot = LxstCallEngine.CallSnapshot(),
    val activeCallLabel: String = "",
    val activeCallDestHash: String = "",
    val activeCallIsVideo: Boolean = false,
    val activeCallIsUnknown: Boolean = false,
    val isCallMuted: Boolean = false,
    val routeHopsByDest: Map<String, Int> = emptyMap(),
    val routeViaByDest: Map<String, String> = emptyMap(),
)

fun formatAttachmentSize(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}

fun LxmfRouter.DeliveryOutcome.isDeliveredDirectly(): Boolean =
    this == LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT ||
        this == LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC

fun LxmfRouter.DeliveryOutcome.toSharedDeliveryStateOrNull(): SharedDeliveryState? = when (this) {
    LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT,
    LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC -> SharedDeliveryState.DELIVERED
    LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED -> SharedDeliveryState.SENT
    LxmfRouter.DeliveryOutcome.FAILED_NO_PATH,
    LxmfRouter.DeliveryOutcome.FAILED_REJECTED -> null
}

fun sanitizeLocalFileName(raw: String, fallback: String = "attachment"): String {
    val base = File(raw).name.trim().ifBlank { fallback }
    return base.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(96).ifBlank { fallback }
}
