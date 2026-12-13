package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.data.LocalIdentityRecord
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.shared.core.SharedConnectivityBadge
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedGroupMember
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedRuntimeSnapshot
import fr.sakemaer.relais.shared.core.SharedTypingSummary
import fr.sakemaer.relais.ui.navigation.ActiveConversation
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination

internal data class ActiveConversationSnapshot(
    val conversationId: String? = null,
    val messages: List<SharedMessage> = emptyList(),
    val groupMembers: List<SharedGroupMember> = emptyList(),
    val typingSummary: SharedTypingSummary? = null,
    val peerRoute: PeerRouteInfo? = null,
)

internal fun loadActiveConversationSnapshot(
    openConv: ActiveConversation?,
    messagesDao: DesktopMessagesDao,
    contactsDao: DesktopContactsGroupsDao,
    engine: DesktopNodeEngine,
    resolveSenderName: (String) -> String,
): ActiveConversationSnapshot {
    if (openConv == null) return ActiveConversationSnapshot()
    val msgs = messagesDao.listMessages(openConv.id)
    val groupMembers = if (openConv.isGroup) contactsDao.listGroupMembers(openConv.id) else emptyList()
    val typing = engine.inboundHandler.getTypingSummary(openConv.id, openConv.isGroup, resolveSenderName)
    val route = if (!openConv.isGroup && openConv.id != SharedConstants.SELF_NOTE_ID) {
        engine.resolvePeerRoute(openConv.id)
    } else null
    return ActiveConversationSnapshot(
        conversationId = openConv.id,
        messages = msgs,
        groupMembers = groupMembers,
        typingSummary = typing,
        peerRoute = route,
    )
}

internal fun DesktopUiState.withActiveConversationSnapshot(snapshot: ActiveConversationSnapshot): DesktopUiState = copy(
    activeConversationId = snapshot.conversationId,
    activeMessages = snapshot.messages,
    activeGroupMembers = snapshot.groupMembers,
    activeTypingSummary = snapshot.typingSummary,
    activePeerRoute = snapshot.peerRoute,
)

internal fun DesktopUiState.clearActiveConversation(clearOverlay: Boolean = false): DesktopUiState = copy(
    navState = navState.copy(
        activeConversation = null,
        overlay = if (clearOverlay) RelaisOverlayDestination.None else navState.overlay,
    ),
).withActiveConversationSnapshot(ActiveConversationSnapshot())

internal fun buildDesktopRuntimeSnapshot(
    local: LocalIdentityRecord?,
    ifaces: List<SharedInterfaceConfig>,
    callSnap: LxstCallEngine.CallSnapshot,
    contactsDao: DesktopContactsGroupsDao,
    messagesDao: DesktopMessagesDao,
    engine: DesktopNodeEngine,
    inboundSeq: Long,
    isCallMuted: Boolean,
): SharedRuntimeSnapshot {
    val online = ifaces.filter { it.isOnline }
    val badge = when {
        online.any { it.type == "TCP_CLIENT" } -> SharedConnectivityBadge.CONNECTED
        online.isNotEmpty() -> SharedConnectivityBadge.LOCAL_ONLY
        engine.transport != null && ifaces.any { it.enabled } -> SharedConnectivityBadge.CONNECTING
        else -> SharedConnectivityBadge.OFFLINE
    }
    val callerDest = callSnap.peerIdentityHex.takeIf { it.isNotBlank() }?.let { contactsDao.findDestByIdentity(it) }
    val callerContact = callerDest?.let { contactsDao.getContact(it) }
    return SharedRuntimeSnapshot(
        nodeRunning = engine.transport != null,
        onboardingDone = local?.onboardingDone == true,
        displayName = local?.displayName.orEmpty(),
        identityHashHex = local?.identityHashHex.orEmpty(),
        lxmfDestHex = local?.lxmfDestHex.orEmpty(),
        publicKeyHex = local?.publicKeyHex.orEmpty(),
        connectivityBadge = badge,
        onlineInterfaces = online.map { it.name },
        pendingQueueCount = messagesDao.countPendingQueue(),
        inboundMessageSeq = inboundSeq,
        activePropagationNodeHex = engine.activePropagationHex(),
        isSyncingPropagation = engine.isSyncingPropagation,
        lastSyncSummary = engine.lastSyncSummary,
        callSnapshot = callSnap,
        activeCallLabel = callerContact?.displayName ?: callSnap.peerIdentityHex.take(10),
        activeCallIsUnknown = callSnap.peerIdentityHex.isNotBlank() && callerContact?.isTrusted != true,
        isCallMuted = isCallMuted,
    )
}
