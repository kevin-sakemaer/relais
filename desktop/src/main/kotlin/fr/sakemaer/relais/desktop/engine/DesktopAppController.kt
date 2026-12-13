package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopBackupService
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopMediaAndTileHelper
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.shared.core.SharedAnnounce
import fr.sakemaer.relais.shared.core.SharedAppSettings
import fr.sakemaer.relais.shared.core.SharedCallRecord
import fr.sakemaer.relais.shared.core.SharedConnectivityBadge
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedConversationItem
import fr.sakemaer.relais.shared.core.SharedGroup
import fr.sakemaer.relais.shared.core.SharedGroupMember
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.SharedMessageRequest
import fr.sakemaer.relais.shared.core.SharedNomadBookmark
import fr.sakemaer.relais.shared.core.SharedRuntimeSnapshot
import fr.sakemaer.relais.shared.core.SharedTelemetryOverview
import fr.sakemaer.relais.shared.core.SharedTelemetryPoint
import fr.sakemaer.relais.shared.core.SharedTypingSummary
import fr.sakemaer.relais.shared.ui.shell.SharedLayoutPolicy
import fr.sakemaer.relais.shared.ui.shell.SharedMainTab
import fr.sakemaer.relais.shared.ui.shell.SharedNavState
import fr.sakemaer.relais.shared.ui.shell.SharedOverlay
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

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
    val blockedContacts: List<SharedContact> = emptyList(),
    val activeMessages: List<SharedMessage> = emptyList(),
    val activeGroupMembers: List<SharedGroupMember> = emptyList(),
    val activeTypingSummary: SharedTypingSummary? = null,
    val interfaces: List<SharedInterfaceConfig> = emptyList(),
    val announces: List<SharedAnnounce> = emptyList(),
    val nomadBookmarks: List<SharedNomadBookmark> = emptyList(),
    val nomadMarkup: String = "",
    val telemetryDialog: SharedTelemetryOverview? = null,
    val lightboxMessage: SharedMessage? = null,
    val playingMessageHash: String? = null,
    val isRecordingVoice: Boolean = false,
    val toastMessage: String? = null,
)

class DesktopAppController(
    private val identityDao: DesktopIdentityNetworkDao,
    private val contactsDao: DesktopContactsGroupsDao,
    private val messagesDao: DesktopMessagesDao,
    private val vault: DesktopVault,
    private val backupService: DesktopBackupService,
    private val audio: DesktopAudioPipeline,
    val platform: DesktopPlatformActions,
    val media: DesktopMediaAndTileHelper,
    private val engine: DesktopNodeEngine,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var inboundSeq = 0L
    private var isCallMuted = false

    private val _state = MutableStateFlow(DesktopUiState())
    val state: StateFlow<DesktopUiState> = _state.asStateFlow()

    init {
        engine.onStateUpdated = { refresh() }
        engine.inboundHandler.onDataChanged = { refresh() }
        engine.inboundHandler.onInboundMessageSeqIncrement = { inboundSeq++ }
        refresh()
        scope.launch { engine.startIfReady(); collectCallState() }
    }

    private suspend fun collectCallState() {
        var prev = LxstCallEngine.CallState.IDLE
        engine.callEngine?.snapshot?.collect { snap ->
            val ongoingNow = SharedLayoutPolicy.isCallOngoing(snap.state)
            val ongoingBefore = SharedLayoutPolicy.isCallOngoing(prev)
            if (ongoingNow && !ongoingBefore) _state.value = _state.value.copy(showCallInDetail = true)
            else if (!ongoingNow) _state.value = _state.value.copy(showCallInDetail = false)
            prev = snap.state
            refresh()
        }
    }

    fun refresh() {
        val local = identityDao.getLocalIdentityRow()
        val settings = identityDao.loadAppSettings()
        val ifaces: List<SharedInterfaceConfig> = engine.onlineInterfaceSummaries()
        val online: List<SharedInterfaceConfig> = ifaces.filter { cfg -> cfg.isOnline }
        val badge = when {
            online.any { cfg -> cfg.type == "TCP_CLIENT" } -> SharedConnectivityBadge.CONNECTED
            online.isNotEmpty() -> SharedConnectivityBadge.LOCAL_ONLY
            engine.transport != null && ifaces.any { cfg -> cfg.enabled } -> SharedConnectivityBadge.CONNECTING
            else -> SharedConnectivityBadge.OFFLINE
        }
        val allConvs = messagesDao.listConversations()
        val activeNav = _state.value.navState
        val openConv = activeNav.activeConversation
        val msgs = openConv?.let { messagesDao.listMessages(it.id) }.orEmpty()
        val groupMembers = if (openConv?.isGroup == true) contactsDao.listGroupMembers(openConv.id) else emptyList()
        val typing = openConv?.let { engine.inboundHandler.getTypingSummary(it.id) { sender -> resolveSenderName(sender) } }
        val callSnap = engine.callEngine?.snapshot?.value ?: LxstCallEngine.CallSnapshot()
        val callerDest = callSnap.peerIdentityHex.takeIf { it.isNotBlank() }?.let { contactsDao.findDestByIdentity(it) }
        val callerContact = callerDest?.let { contactsDao.getContact(it) }

        val enrichedChats = allConvs.filter { !it.isArchived }.map { c ->
            c.copy(typingSummary = engine.inboundHandler.getTypingSummary(c.id) { resolveSenderName(it) })
        }

        _state.value = _state.value.copy(
            runtime = SharedRuntimeSnapshot(
                nodeRunning = engine.transport != null,
                onboardingDone = local?.onboardingDone == true,
                displayName = local?.displayName.orEmpty(),
                identityHashHex = local?.identityHashHex.orEmpty(),
                lxmfDestHex = local?.lxmfDestHex.orEmpty(),
                publicKeyHex = local?.publicKeyHex.orEmpty(),
                connectivityBadge = badge,
                onlineInterfaces = online.map { cfg -> cfg.name },
                pendingQueueCount = messagesDao.countPendingQueue(),
                inboundMessageSeq = inboundSeq,
                activePropagationNodeHex = settings.selectedPropagationNodeHex,
                isSyncingPropagation = engine.isSyncingPropagation,
                lastSyncSummary = engine.lastSyncSummary,
                callSnapshot = callSnap,
                activeCallLabel = callerContact?.displayName ?: callSnap.peerIdentityHex.take(10),
                activeCallIsUnknown = callSnap.peerIdentityHex.isNotBlank() && callerContact?.isTrusted != true,
                isCallMuted = isCallMuted,
            ),
            settings = settings,
            chats = enrichedChats,
            archivedChats = allConvs.filter { it.isArchived },
            pendingRequests = messagesDao.listPendingRequests(),
            pendingGroupInvites = contactsDao.listGroups("PENDING_INVITE"),
            calls = identityDao.listCalls(),
            missedCallsCount = identityDao.countUnreadMissedCalls(),
            trustedContacts = contactsDao.listContactsByTrust("TRUSTED"),
            blockedContacts = contactsDao.listContactsByTrust("BLOCKED"),
            activeMessages = msgs,
            activeGroupMembers = groupMembers,
            activeTypingSummary = typing,
            interfaces = ifaces,
            announces = identityDao.listAnnounces(),
            nomadBookmarks = identityDao.listNomadBookmarks(),
        )
    }

    fun completeOnboarding(name: String) {
        scope.launch {
            identityDao.resolveOrCreateIdentity(name, onboardingDone = true)
            engine.startIfReady()
            launch { collectCallState() }
            refresh()
        }
    }

    fun selectRailTab(tab: SharedMainTab) {
        val cur = _state.value
        val switching = cur.navState.selectedTab != tab || SharedLayoutPolicy.isFullWorkspaceOverlay(cur.navState.overlay)
        val ongoing = SharedLayoutPolicy.isCallOngoing(cur.runtime.callSnapshot.state)
        if (tab == SharedMainTab.CALLS) scope.launch { identityDao.markCallsRead(); refresh() }
        _state.value = cur.copy(
            navState = SharedLayoutPolicy.selectSplitRailTab(cur.navState, tab),
            showCallInDetail = if (switching) ongoing && tab == SharedMainTab.CALLS else cur.showCallInDetail,
        )
        refresh()
    }

    fun openConversation(id: String, isGroup: Boolean) {
        val next = _state.value.navState.openConversation(id, isGroup)
        _state.value = _state.value.copy(navState = next, showCallInDetail = false)
        scope.launch {
            val newlyRead = messagesDao.markConversationRead(id)
            if (newlyRead.isNotEmpty() && !isGroup) engine.sendReadReceipts(id, newlyRead)
            refresh()
        }
    }

    fun updateNavState(next: SharedNavState) { _state.value = _state.value.copy(navState = next) }
    fun setShowCallInDetail(show: Boolean) { _state.value = _state.value.copy(showCallInDetail = show) }
    fun clearToast() { _state.value = _state.value.copy(toastMessage = null) }
    fun showToast(msg: String) { _state.value = _state.value.copy(toastMessage = msg) }

    fun sendText(convId: String, isGroup: Boolean, text: String, replyTo: SharedMessage?) {
        scope.launch { engine.sendTextOrMedia(convId, isGroup, text, SharedMessageKind.TEXT, replyTo = replyTo) }
    }

    fun sendFile(convId: String, isGroup: Boolean, file: File) {
        scope.launch {
            val raw = runCatching { file.readBytes() }.getOrNull() ?: return@launch
            val isImg = LxmfAttachmentsCodec.isImageFileName(file.name)
            val isVid = LxmfAttachmentsCodec.isVideoFileName(file.name)
            val bytes = if (isImg) media.stripExifIfImage(raw, file.name) else raw
            val kind = when {
                isImg -> SharedMessageKind.IMAGE
                isVid -> SharedMessageKind.VIDEO
                else -> SharedMessageKind.FILE
            }
            engine.sendTextOrMedia(convId, isGroup, "", kind, bytes, file.name, LxmfAttachmentsCodec.guessMimeForFileName(file.name))
        }
    }

    fun toggleVoiceRecord(convId: String, isGroup: Boolean) {
        if (!_state.value.isRecordingVoice) {
            if (audio.startVoiceNoteRecording()) _state.value = _state.value.copy(isRecordingVoice = true)
            else showToast("Microphone unavailable")
        } else {
            _state.value = _state.value.copy(isRecordingVoice = false)
            val recorded = audio.stopVoiceNoteRecording() ?: return
            scope.launch {
                engine.sendTextOrMedia(convId, isGroup, "", SharedMessageKind.AUDIO, recorded.first, "voice.ogg", "audio/ogg", recorded.second)
            }
        }
    }

    fun toggleVoicePlay(msg: SharedMessage) {
        if (_state.value.playingMessageHash == msg.messageHash) {
            audio.stopVoiceNotePlayback(); _state.value = _state.value.copy(playingMessageHash = null)
        } else {
            val bytes = vault.readAttachmentBytes(msg.attachmentPath) ?: return
            _state.value = _state.value.copy(playingMessageHash = msg.messageHash)
            audio.playVoiceNote(bytes) { _state.value = _state.value.copy(playingMessageHash = null) }
        }
    }

    fun toggleReaction(msg: SharedMessage, emoji: String) {
        val myDest = _state.value.runtime.lxmfDestHex.lowercase()
        val already = msg.reactions.any { it.senderHash.equals(myDest, true) && it.emoji == emoji }
        messagesDao.toggleReaction(msg.messageHash, msg.conversationId, myDest, emoji, remove = already)
        refresh()
        val r = engine.router ?: return
        scope.launch {
            r.sendMessage(RelaisCryptoPrimitives.hexToBytes(msg.conversationId), fields = LxmfInteractionCodec.encodeReactionFields(msg.messageHash, emoji, remove = already))
        }
    }

    fun addScannedContact(parsed: LxmaUriCodec.ParsedLxmaUri): String {
        contactsDao.upsertContact(parsed.destHashHex, parsed.displayName ?: parsed.destHashHex.take(8), publicKeyHex = parsed.publicKeyHex.orEmpty(), trustState = "TRUSTED")
        refresh()
        return parsed.destHashHex
    }

    fun createGroup(name: String, memberDests: List<String>) {
        val myDest = _state.value.runtime.lxmfDestHex.lowercase()
        val gid = RelaisCryptoPrimitives.toHexLower(RelaisCryptoPrimitives.randomBytes(16))
        contactsDao.upsertGroup(gid, name, "ACTIVE")
        val members = (memberDests + myDest).distinct().map { d ->
            val c = contactsDao.getContact(d)
            val n = if (d.equals(myDest, true)) _state.value.runtime.displayName else c?.displayName ?: d.take(8)
            val pk = if (d.equals(myDest, true)) _state.value.runtime.publicKeyHex else c?.publicKeyHex.orEmpty()
            contactsDao.addGroupMember(gid, d, n, pk)
            LxmfGroupCodec.GroupMemberDescriptor(d, n, pk.takeIf { it.length == 128 })
        }
        openConversation(gid, true)
        val r = engine.router ?: return
        scope.launch {
            val fields = LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(gid, LxmfGroupCodec.GroupAction.INVITE, name, members, myDest))
            members.filter { !it.destHashHex.equals(myDest, true) }.forEach { m ->
                r.sendMessage(RelaisCryptoPrimitives.hexToBytes(m.destHashHex), fields = fields)
            }
        }
    }

    fun openTelemetry(destHash: String) {
        val c = contactsDao.getContact(destHash) ?: return
        val rows = contactsDao.listRecentTelemetryJson(destHash, sinceMs = System.currentTimeMillis() - 86_400_000L)
        val pts = rows.map { (tsMs, json) -> parseTelemetryJson(tsMs / 1000L, json) }
        _state.value = _state.value.copy(telemetryDialog = SharedTelemetryOverview(destHash, c.displayName, pts))
    }

    fun dismissTelemetry() { _state.value = _state.value.copy(telemetryDialog = null) }
    fun setLightbox(msg: SharedMessage?) { _state.value = _state.value.copy(lightboxMessage = msg) }
    fun toggleMute() { isCallMuted = !isCallMuted; audio.setMuted(isCallMuted); refresh() }

    fun saveDisplayName(name: String) { identityDao.updateDisplayNameAndOnboarding(name, true); engine.router?.setDisplayName(name); refresh() }
    fun setTheme(mode: SharedThemeMode) { identityDao.putSetting("theme_mode", mode.code); refresh() }
    fun setPrivacy(key: String, enabled: Boolean) { identityDao.putSetting(key, if (enabled) "1" else "0"); refresh() }
    fun toggleInterface(id: String, enabled: Boolean) { identityDao.setInterfaceEnabled(id, enabled); scope.launch { engine.reloadInterfaces(); refresh() } }
    fun saveTcpInterface(id: String?, name: String, host: String, port: Int, ifacNet: String, ifacPass: String) {
        identityDao.upsertTcpInterface(id ?: "tcp_${UUID.randomUUID().toString().take(8)}", name, host, port, ifacNet, ifacPass)
        scope.launch { engine.reloadInterfaces(); refresh() }
    }
    fun deleteInterface(id: String) { identityDao.deleteInterface(id); scope.launch { engine.reloadInterfaces(); refresh() } }
    fun selectPropNode(hex: String) {
        identityDao.putSetting("selected_propagation_node", hex)
        engine.router?.propagationNodeDestHash = RelaisCryptoPrimitives.hexToBytes(hex)
        refresh()
    }
    fun syncPropagation() { scope.launch { engine.syncPropagationNow() } }
    fun announceNow() { scope.launch { engine.announceNow(); showToast("Announce sent") } }
    fun selectCallProfile(profile: LxstCallProfile) { identityDao.putSetting("default_call_profile", profile.id.toString()); engine.selectCallProfile(profile); refresh() }
    fun fetchNomad(nodeHash: String, path: String) { scope.launch { val out = engine.fetchNomadPage(nodeHash, path); _state.value = _state.value.copy(nomadMarkup = out) } }
    fun requestTelemetry(destHash: String) { scope.launch { engine.router?.sendMessage(RelaisCryptoPrimitives.hexToBytes(destHash), fields = mapOf(LxmfConstants.FIELD_COMMANDS to LxmfTelemetryCodec.encodeTelemeterRequestCommand())) } }
    fun acceptRequest(dest: String) { contactsDao.setTrustState(dest, "TRUSTED"); refresh() }
    fun deleteRequest(dest: String) { messagesDao.deleteConversation(dest); contactsDao.deleteContact(dest); refresh() }
    fun blockContact(dest: String) { contactsDao.setTrustState(dest, "BLOCKED"); _state.value = _state.value.copy(navState = _state.value.navState.copy(activeConversation = null, overlay = SharedOverlay.None)); refresh() }
    fun unblockContact(dest: String) { contactsDao.setTrustState(dest, "TRUSTED"); refresh() }
    fun renameContact(dest: String, name: String) { contactsDao.renameContact(dest, name); refresh() }
    fun deleteMessage(msg: SharedMessage) { messagesDao.deleteMessage(msg.messageHash); refresh() }
    fun togglePref(convId: String, col: String, value: Boolean) { messagesDao.setPref(convId, col, value); refresh() }
    fun deleteConv(convId: String) { messagesDao.deleteConversation(convId); _state.value = _state.value.copy(navState = _state.value.navState.copy(activeConversation = null)); refresh() }
    fun addContact(dest: String, name: String, idHash: String = "", pk: String = "") { contactsDao.upsertContact(dest, name, idHash, pk, "TRUSTED"); refresh() }
    fun startCall(dest: String) = engine.startCall(dest)
    fun answerCall() = engine.answerCall()
    fun hangupCall() = engine.hangupCall()
    fun togglePtt() = engine.togglePttMode()
    fun setPttTalking(talking: Boolean) = engine.setPttTalking(talking)
    fun sendTyping(convId: String, active: Boolean) = engine.sendTyping(convId, active)
    fun introduce(targetDest: String, peer: SharedContact) { scope.launch { val r = engine.router ?: return@launch; r.sendMessage(RelaisCryptoPrimitives.hexToBytes(targetDest), content = peer.displayName, fields = fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec.encodeFields(fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec.ContactCardPayload(peer.destHash, peer.displayName, peer.publicKeyHex))) } }
    fun acceptGroup(gid: String) { contactsDao.upsertGroup(gid, contactsDao.getGroup(gid)?.name ?: "Group", "ACTIVE"); refresh() }
    fun declineGroup(gid: String) { contactsDao.leaveOrDeleteGroup(gid); refresh() }
    fun renameGroup(gid: String, name: String) { contactsDao.upsertGroup(gid, name, "ACTIVE"); refresh() }
    fun addMemberToGroup(gid: String, dest: String) { contactsDao.getContact(dest)?.let { contactsDao.addGroupMember(gid, dest, it.displayName, it.publicKeyHex) }; refresh() }
    fun leaveGroup(gid: String) { contactsDao.leaveOrDeleteGroup(gid); _state.value = _state.value.copy(navState = _state.value.navState.copy(activeConversation = null, overlay = SharedOverlay.None)); refresh() }

    fun exportBackup(passphrase: String, file: File) {
        scope.launch { runCatching { file.writeBytes(backupService.exportEncrypted(passphrase)); showToast("Backup exported") }.onFailure { showToast("Export failed") } }
    }

    fun importBackup(passphrase: String, file: File) {
        scope.launch {
            val ok = runCatching { backupService.importEncrypted(file.readBytes(), passphrase) }.getOrDefault(false)
            if (ok) { engine.startIfReady(); launch { collectCallState() }; showToast("Backup imported"); refresh() }
            else showToast("Wrong passphrase or corrupt backup")
        }
    }

    fun saveVaultFileTo(msg: SharedMessage, destFile: File) {
        val bytes = vault.readAttachmentBytes(msg.attachmentPath) ?: return
        runCatching { destFile.writeBytes(bytes); showToast("Saved: ${destFile.name}") }
    }

    fun openVaultFileExternally(msg: SharedMessage) {
        val bytes = vault.readAttachmentBytes(msg.attachmentPath) ?: return
        val tmp = File.createTempFile("relais_", "_${msg.attachmentName.ifBlank { "file" }}")
        tmp.deleteOnExit(); tmp.writeBytes(bytes)
        platform.openFileExternally(tmp)
    }

    fun resolveSenderName(destHash: String): String =
        if (destHash.equals(_state.value.runtime.lxmfDestHex, true)) _state.value.runtime.displayName
        else contactsDao.getContact(destHash)?.displayName ?: destHash.take(8)

    private fun parseTelemetryJson(tsSec: Long, json: String): SharedTelemetryPoint {
        fun num(key: String): Double? = Regex("\"$key\":([-0-9.]+)").find(json)?.groupValues?.get(1)?.toDoubleOrNull()
        val batt = Regex("\"batt\":([0-9]+)").find(json)?.groupValues?.get(1)?.toIntOrNull()
        val chg = Regex("\"chg\":(true|false)").find(json)?.groupValues?.get(1)?.toBooleanStrictOrNull()
        return SharedTelemetryPoint(tsSec, num("lat"), num("lon"), num("alt"), num("spd"), num("brg"), num("acc"), batt, chg, num("temp"))
    }
}
