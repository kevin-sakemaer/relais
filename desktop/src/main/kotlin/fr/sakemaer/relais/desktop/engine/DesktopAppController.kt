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
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryParser
import fr.sakemaer.relais.features.messaging.domain.MessageReactionPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.SharedTelemetryOverview
import fr.sakemaer.relais.shared.ui.shell.SharedLayoutPolicy
import fr.sakemaer.relais.shared.ui.shell.SharedMainTab
import fr.sakemaer.relais.shared.ui.shell.SharedNavState
import fr.sakemaer.relais.shared.ui.shell.SharedWindowMode
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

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
    private val refreshLock = Any()
    private val exportHelper = DesktopAttachmentExportHelper(vault.dirs, vault, platform)
    private val callCoordinator = DesktopCallCoordinator(identityDao, contactsDao, audio, platform)
    private var inboundSeq = 0L
    private var isCallMuted = false
    private val windowFocused = AtomicBoolean(true)
    @Volatile
    private var currentWindowMode: SharedWindowMode = SharedWindowMode.EXPANDED_SPLIT

    private val _state = MutableStateFlow(DesktopUiState())
    val state: StateFlow<DesktopUiState> = _state.asStateFlow()

    init {
        engine.onStateUpdated = { refresh() }
        engine.inboundHandler.onDataChanged = { refresh() }
        engine.inboundHandler.onInboundMessageSeqIncrement = { inboundSeq++ }
        engine.inboundHandler.isWindowFocusedProvider = { windowFocused.get() }
        engine.inboundHandler.visibleConversationIdProvider = { visibleConversationFor(_state.value.navState, _state.value.showCallInDetail)?.id }
        refresh()
        scope.launch { engine.startIfReady(); startObservingCalls() }
    }

    fun setWindowFocused(focused: Boolean) { if (windowFocused.getAndSet(focused) != focused && focused) scope.launch { refresh() } }

    fun setWindowAttentionHandler(handler: (() -> Unit)?) { callCoordinator.onRequestWindowAttention = handler }

    private fun startObservingCalls() = callCoordinator.observeCallEngine(
        scope = scope,
        callEngine = engine.callEngine,
        onCallDetailVisibilityChanged = { visible -> _state.update { it.copy(showCallInDetail = visible) } },
        onResetMute = { isCallMuted = false },
        onRefresh = ::refresh,
        transport = engine.transport,
        routeResolver = engine::resolvePeerRoute,
        onlineIfacesProvider = engine::onlineInterfaceSummaries,
    )
    val videoCall: DesktopVideoCallBridge? get() = callCoordinator.videoBridge

    fun refresh(): Unit = synchronized(refreshLock) {
        if (!scope.isActive) return
        val local = identityDao.getLocalIdentityRow()
        val settings = identityDao.loadAppSettings()
        val ifaces: List<SharedInterfaceConfig> = engine.onlineInterfaceSummaries()
        val callSnap = engine.callEngine?.snapshot?.value ?: LxstCallEngine.CallSnapshot()
        val curState = _state.value
        val activeNav = curState.navState
        markVisibleConversationRead(activeNav, curState.showCallInDetail, callSnap.state)
        val allConvs = messagesDao.listConversations(includePendingRequests = settings.privacy.allowUnknownMessages)
        val activeConv = activeNav.activeConversation
        val snap = loadActiveConversationSnapshot(activeConv, messagesDao, contactsDao, engine, ::resolveSenderName)
        val activeProfile = activeConv?.let {
            DesktopMediaSendHelper.resolveEffectiveProfile(it.id, it.isGroup, snap.peerRoute, ifaces, identityDao, engine.transport, contactsDao, engine::resolvePeerRoute)
        } ?: fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.resolveProfile(settings.mediaQualityMode, null, emptyList())
        val trustedList = contactsDao.listContactsByTrust("TRUSTED")
        val pendingList = contactsDao.listContactsByTrust("REQUEST_PENDING")
        val videoSnap = videoCall?.snapshot?.value ?: fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot()
        val runtimeSnap = buildDesktopRuntimeSnapshot(local, ifaces, callSnap, contactsDao, messagesDao, engine, inboundSeq, isCallMuted, videoSnap)
        val (enrichedChats, enrichedArchived) = enrichDesktopConversations(allConvs, (trustedList + pendingList).associateBy { it.destHash.lowercase() }, runtimeSnap) { id, isGrp -> engine.inboundHandler.getTypingSummary(id, isGrp, ::resolveSenderName) }

        var needsFollowUpRefresh = false
        _state.update { latest ->
            val convChanged = latest.navState.activeConversation != activeNav.activeConversation
            if (convChanged) needsFollowUpRefresh = true
            latest.copy(
                runtime = runtimeSnap,
                settings = settings,
                chats = enrichedChats,
                archivedChats = enrichedArchived,
                pendingRequests = if (settings.privacy.allowUnknownMessages) emptyList() else messagesDao.listPendingRequests(),
                pendingGroupInvites = contactsDao.listGroups("PENDING_INVITE"),
                calls = identityDao.listCalls(),
                missedCallsCount = identityDao.countUnreadMissedCalls(),
                trustedContacts = trustedList,
                pendingContacts = pendingList,
                blockedContacts = contactsDao.listContactsByTrust("BLOCKED"),
                activeConversationId = if (convChanged) latest.activeConversationId else snap.conversationId,
                activeMessages = if (convChanged) latest.activeMessages else snap.messages,
                activeGroupMembers = if (convChanged) latest.activeGroupMembers else snap.groupMembers,
                activeTypingSummary = if (convChanged) latest.activeTypingSummary else snap.typingSummary,
                activePeerRoute = if (convChanged) latest.activePeerRoute else snap.peerRoute,
                activeMediaProfile = if (convChanged) latest.activeMediaProfile else activeProfile,
                interfaces = ifaces,
                announces = identityDao.listAnnounces(),
                propagationAnnounces = identityDao.listAnnouncesByAspect("lxmf.propagation", 200),
                nomadBookmarks = identityDao.listNomadBookmarks(),
                uploadProgressByMessage = engine.uploadProgressByMessage,
            )
        }
        if (needsFollowUpRefresh) scope.launch { refresh() }
    }

    fun completeOnboarding(name: String) {
        scope.launch {
            identityDao.resolveOrCreateIdentity(name, onboardingDone = true)
            engine.startIfReady(); startObservingCalls(); refresh()
        }
    }

    fun selectRailTab(tab: SharedMainTab) {
        val cur = _state.value
        val switching = cur.navState.selectedTab != tab || SharedLayoutPolicy.isFullWorkspaceOverlay(cur.navState.overlay)
        val nextNav = SharedLayoutPolicy.selectSplitRailTab(cur.navState, tab)
        val convChanged = nextNav.activeConversation != cur.navState.activeConversation
        val snap = if (convChanged) loadActiveConversationSnapshot(nextNav.activeConversation, messagesDao, contactsDao, engine, ::resolveSenderName) else null
        val ongoing = SharedLayoutPolicy.isCallOngoing(cur.runtime.callSnapshot.state)
        if (tab == SharedMainTab.CALLS) scope.launch { identityDao.markCallsRead(); refresh() }
        _state.update { latest ->
            val updated = latest.copy(
                navState = nextNav,
                showCallInDetail = if (switching) ongoing && tab == SharedMainTab.CALLS else latest.showCallInDetail,
            )
            if (snap != null) updated.withActiveConversationSnapshot(snap) else updated
        }
        scope.launch { refresh() }
    }

    fun openConversation(id: String, isGroup: Boolean) {
        val next = _state.value.navState.openConversation(id, isGroup)
        val snap = loadActiveConversationSnapshot(next.activeConversation, messagesDao, contactsDao, engine, ::resolveSenderName)
        _state.update { latest ->
            latest.copy(navState = next, showCallInDetail = false).withActiveConversationSnapshot(snap)
        }
        if (!isGroup && id != SharedConstants.SELF_NOTE_ID) engine.requestPeerRouteIfMissing(id)
        scope.launch { refresh() }
    }

    fun updateNavState(next: SharedNavState) {
        val prevConv = _state.value.navState.activeConversation
        val convChanged = next.activeConversation != prevConv
        val snap = if (convChanged) loadActiveConversationSnapshot(next.activeConversation, messagesDao, contactsDao, engine, ::resolveSenderName) else null
        _state.update { latest ->
            val updated = latest.copy(navState = next)
            if (snap != null) updated.withActiveConversationSnapshot(snap) else updated
        }
        val becameVisible = visibleConversationFor(next, _state.value.showCallInDetail)
        val profileDest = (next.overlay as? fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination.ContactProfile)?.destHash
        if (profileDest != null) engine.requestPeerRouteIfMissing(profileDest)
        if (becameVisible != null) {
            if (!becameVisible.isGroup && becameVisible.id != SharedConstants.SELF_NOTE_ID) engine.requestPeerRouteIfMissing(becameVisible.id)
            scope.launch { refresh() }
        }
    }

    fun setShowCallInDetail(show: Boolean) {
        val cur = _state.value
        _state.value = cur.copy(showCallInDetail = show)
        if (!show && visibleConversationFor(cur.navState, false) != null) scope.launch { refresh() }
    }

    fun setWindowMode(mode: SharedWindowMode) {
        if (currentWindowMode == mode) return
        currentWindowMode = mode
        val cur = _state.value
        if (visibleConversationFor(cur.navState, cur.showCallInDetail) != null) scope.launch { refresh() }
    }

    private fun visibleConversationFor(nav: SharedNavState, showCall: Boolean, callState: LxstCallEngine.CallState = _state.value.runtime.callSnapshot.state) =
        SharedLayoutPolicy.resolveVisibleConversation(currentWindowMode, nav, callState, showCall)

    private fun markVisibleConversationRead(nav: SharedNavState, showCall: Boolean, callState: LxstCallEngine.CallState) {
        if (!windowFocused.get()) return
        val visible = visibleConversationFor(nav, showCall, callState) ?: return
        val newlyRead = messagesDao.markConversationRead(visible.id)
        val isSelfNote = visible.id == SharedConstants.SELF_NOTE_ID
        val peerSupports = !visible.isGroup && !isSelfNote && (contactsDao.getContact(visible.id)?.supportsReadReceipts == true)
        if (newlyRead.isNotEmpty() && peerSupports) engine.sendReadReceipts(visible.id, newlyRead)
    }
    fun clearToast() { _state.value = _state.value.copy(toastMessage = null) }
    fun showToast(msg: String) { _state.value = _state.value.copy(toastMessage = msg) }

    fun updateDraft(convId: String, text: String) { _state.update { it.withDraft(convId, text) } }
    fun setReplyTarget(convId: String, target: SharedMessage?) { _state.update { it.withReplyTarget(convId, target) } }
    fun clearPendingAttachment(convId: String) { _state.update { it.withPendingAttachment(convId, null) } }

    fun sendText(convId: String, isGroup: Boolean, text: String, replyTo: SharedMessage?) {
        var staged: DesktopPendingAttachment? = null
        _state.update { cur ->
            staged = cur.pendingAttachmentsByConversation[convId.lowercase()]
            val next = cur.withDraft(convId, "").withReplyTarget(convId, null).withPendingAttachment(convId, null)
            if (staged != null) next.withPreparingMedia(convId, true) else next
        }
        val att = staged
        if (att != null) DesktopPendingAttachmentHelper.sendStagedAsync(scope, _state, convId, isGroup, att.file, text.trim(), replyTo, engine, identityDao, contactsDao, media, vault, ::showToast)
        else if (text.isNotBlank()) scope.launch { engine.sendTextOrMedia(convId, isGroup, text, SharedMessageKind.TEXT, replyTo = replyTo) }
    }

    fun stageFile(convId: String, isGroup: Boolean, file: File) =
        DesktopPendingAttachmentHelper.stageAsync(scope, _state, convId, isGroup, file, engine, identityDao, contactsDao, media, vault, ::showToast)

    fun resolveContactMediaProfile(destHash: String) = DesktopMediaSendHelper.resolveEffectiveProfile(destHash, false, engine.resolvePeerRoute(destHash), engine.onlineInterfaceSummaries(), identityDao, engine.transport)
    fun sendFile(convId: String, isGroup: Boolean, file: File) { scope.launch { DesktopPendingAttachmentHelper.sendStagedAttachment(convId, isGroup, file, "", null, engine, identityDao, contactsDao, media, vault)?.let(::showToast) } }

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
        if (!MessageReactionPolicy.canToggleReactionPill(msg.outgoing, already)) return
        messagesDao.toggleReaction(msg.messageHash, msg.conversationId, myDest, emoji, remove = already)
        refresh()
        val r = engine.router ?: return
        scope.launch {
            val fields = LxmfInteractionCodec.encodeReactionFields(msg.messageHash, emoji, remove = already) + fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec.encodeCapabilityFields(LxmfConstants.CAP_DEFAULT_MASK)
            r.sendMessage(RelaisCryptoPrimitives.hexToBytes(msg.conversationId), fields = fields)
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
        val nowMs = System.currentTimeMillis()
        val rows = contactsDao.listRecentTelemetryJson(destHash, sinceMs = nowMs - ContactLocationTrack.LAST_24_HOURS_MS)
        val pairs = rows.map { (tsMs, json) -> json to tsMs }
        val overview = ContactTelemetryParser.buildOverview(last24hSamples = pairs, latestFallback = null, nowMs = nowMs)
        _state.value = _state.value.copy(telemetryDialog = SharedTelemetryOverview(destHash, c.displayName, overview))
    }

    fun dismissTelemetry() { _state.value = _state.value.copy(telemetryDialog = null) }
    fun setLightbox(msg: SharedMessage?) { _state.value = _state.value.copy(lightboxMessage = msg) }
    fun toggleMute() { isCallMuted = !isCallMuted; audio.setMuted(isCallMuted); refresh() }

    fun saveDisplayName(name: String) { identityDao.updateDisplayNameAndOnboarding(name, true); engine.router?.setDisplayName(name); refresh() }
    fun setTheme(mode: SharedThemeMode) { identityDao.putSetting("theme_mode", mode.code); refresh() }
    fun setPrivacy(key: String, enabled: Boolean) { identityDao.putSetting(key, if (enabled) "1" else "0"); refresh() }
    fun setMediaQualityMode(mode: fr.sakemaer.relais.features.media.domain.MediaQualityMode, disableLoraIfNeeded: Boolean = false): Boolean {
        val (applied, loraDisabled) = DesktopMediaSendHelper.applyMediaQualityMode(identityDao, mode, disableLoraIfNeeded)
        if (!applied) return false
        if (loraDisabled) scope.launch { engine.reloadInterfaces(); refresh() } else refresh(); return true
    }
    fun toggleInterface(id: String, enabled: Boolean) {
        if (!DesktopMediaSendHelper.canEnableInterface(identityDao, id, enabled)) return
        identityDao.setInterfaceEnabled(id, enabled); scope.launch { engine.reloadInterfaces(); refresh() }
    }
    fun saveTcpInterface(id: String?, name: String, host: String, port: Int, ifacNet: String, ifacPass: String) {
        identityDao.upsertTcpInterface(id ?: "tcp_${UUID.randomUUID().toString().take(8)}", name, host, port, ifacNet, ifacPass)
        scope.launch { engine.reloadInterfaces(); refresh() }
    }
    fun deleteInterface(id: String) { identityDao.deleteInterface(id); scope.launch { engine.reloadInterfaces(); refresh() } }
    fun setPropagationConfig(mode: String, manualHex: String) { engine.setPropagationConfig(mode, manualHex); refresh() }
    fun syncPropagation() { scope.launch { engine.syncPropagationNow(force = true) } }
    fun announceNow() { scope.launch { engine.announceNow(); showToast("Announce sent") } }
    fun selectCallProfile(profile: LxstCallProfile) { identityDao.putSetting("default_call_profile", profile.id.toString()); engine.selectCallProfile(profile); refresh() }
    fun fetchNomad(nodeHash: String, path: String) { scope.launch { val out = engine.fetchNomadPage(nodeHash, path); _state.value = _state.value.copy(nomadMarkup = out) } }
    fun acceptRequest(dest: String) { contactsDao.setTrustState(dest, "TRUSTED"); refresh() }
    fun deleteRequest(dest: String) { messagesDao.deleteConversation(dest); contactsDao.deleteContact(dest); refresh() }
    fun blockContact(dest: String) { contactsDao.setTrustState(dest, "BLOCKED"); _state.update { it.clearActiveConversation(clearOverlay = true) }; refresh() }
    fun unblockContact(dest: String) { contactsDao.setTrustState(dest, "TRUSTED"); refresh() }
    fun renameContact(dest: String, name: String) { contactsDao.renameContact(dest, name); refresh() }
    fun deleteMessage(msg: SharedMessage) { engine.cancelUpload(msg.messageHash); messagesDao.deleteMessage(msg.messageHash); refresh() }
    fun forwardMessage(sourceHash: String, targets: List<Pair<String, Boolean>>, onDone: (Int) -> Unit = {}) { scope.launch { val n = engine.forwardPrepared(sourceHash, targets); refresh(); onDone(n) } }
    fun cancelUpload(msg: SharedMessage) = engine.cancelUpload(msg.messageHash)
    fun retryMessage(msg: SharedMessage) = engine.retryFailedMessage(msg.messageHash)
    fun togglePref(convId: String, col: String, value: Boolean) { messagesDao.setPref(convId, col, value); refresh() }
    fun deleteConv(convId: String) { messagesDao.deleteConversation(convId); _state.update { it.clearActiveConversation() }; refresh() }
    fun addContact(dest: String, name: String, idHash: String = "", pk: String = "") { contactsDao.upsertContact(dest, name, idHash, pk, "TRUSTED"); refresh() }
    fun addSharedContactFromMetadata(metadataJson: String) {
        val (hash, name, pk) = DesktopMediaSendHelper.parseSharedContactMetadata(metadataJson) ?: return
        addContact(hash, name, pk = pk)
    }
    fun startCall(dest: String, withVideo: Boolean = false) { if (SharedLayoutPolicy.isCallOngoing(_state.value.runtime.callSnapshot.state)) return; callCoordinator.prepareOutboundVideo(dest, withVideo); engine.startCall(dest) }
    fun answerCall(withVideo: Boolean = false) = callCoordinator.answerCall(scope, engine.callEngine, withVideo)
    fun hangupCall() = callCoordinator.hangupCall(scope, engine.callEngine)
    fun togglePtt() = engine.togglePttMode()
    fun setPttTalking(talking: Boolean) = engine.setPttTalking(talking)
    fun sendTyping(convId: String, active: Boolean) = engine.sendTyping(convId, active)
    fun introduce(targetDest: String, otherDest: String, note: String = "") { scope.launch { DesktopContactProfileHelper.introduceTwoContacts(targetDest, otherDest, note, contactsDao, engine.router) } }
    internal fun loadContactProfileMeta(destHash: String) = DesktopContactProfileHelper.loadContactProfileMeta(destHash, contactsDao, messagesDao, _state.value.announces)
    fun acceptGroup(gid: String) { contactsDao.upsertGroup(gid, contactsDao.getGroup(gid)?.name ?: "Group", "ACTIVE"); refresh() }
    fun declineGroup(gid: String) { contactsDao.leaveOrDeleteGroup(gid); refresh() }
    fun renameGroup(gid: String, name: String) { contactsDao.upsertGroup(gid, name, "ACTIVE"); refresh() }
    fun addMemberToGroup(gid: String, dest: String) { contactsDao.getContact(dest)?.let { contactsDao.addGroupMember(gid, dest, it.displayName, it.publicKeyHex) }; refresh() }
    fun leaveGroup(gid: String) { contactsDao.leaveOrDeleteGroup(gid); _state.update { it.clearActiveConversation(clearOverlay = true) }; refresh() }
    fun exportBackup(passphrase: String, file: File) { scope.launch { runCatching { file.writeBytes(backupService.exportEncrypted(passphrase)); showToast("Backup exported") }.onFailure { showToast("Export failed") } } }
    fun importBackup(passphrase: String, file: File) {
        scope.launch {
            if (runCatching { backupService.importEncrypted(file.readBytes(), passphrase) }.getOrDefault(false)) {
                engine.startIfReady(); startObservingCalls(); showToast("Backup imported"); refresh()
            } else showToast("Wrong passphrase or corrupt backup")
        }
    }

    fun saveVaultFileTo(msg: SharedMessage, destFile: File) { scope.launch { exportHelper.saveTo(msg, destFile, ::showToast) } }
    fun openVaultFileExternally(msg: SharedMessage) { scope.launch { exportHelper.openExternally(msg, ::showToast) } }
    fun resolveSenderName(destHash: String): String =
        if (destHash.equals(_state.value.runtime.lxmfDestHex, true)) _state.value.runtime.displayName
        else contactsDao.getContact(destHash)?.displayName ?: destHash.take(8)

    fun shutdown() {
        callCoordinator.shutdown(); engine.onStateUpdated = null; engine.inboundHandler.onDataChanged = null
        val job = scope.coroutineContext[Job]; scope.cancel(); runBlocking { withTimeoutOrNull(1_500L) { job?.join() } }; synchronized(refreshLock) {}
    }
}
