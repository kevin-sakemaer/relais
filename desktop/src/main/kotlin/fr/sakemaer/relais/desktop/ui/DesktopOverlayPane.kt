package fr.sakemaer.relais.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import fr.sakemaer.relais.desktop.engine.DesktopAppController
import fr.sakemaer.relais.shared.ui.theme.tr
import fr.sakemaer.relais.desktop.engine.DesktopUiState
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedGroup
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.screens.SharedAdvancedWorkspace
import fr.sakemaer.relais.shared.ui.screens.SharedArchivedChatsPane
import fr.sakemaer.relais.shared.ui.screens.SharedContactProfilePane
import fr.sakemaer.relais.shared.ui.screens.SharedContactsPickerPane
import fr.sakemaer.relais.shared.ui.screens.SharedCreateGroupPane
import fr.sakemaer.relais.shared.ui.screens.SharedGroupInfoPane
import fr.sakemaer.relais.shared.ui.screens.SharedMediaGalleryPane
import fr.sakemaer.relais.shared.ui.screens.SharedMessageRequestsPane
import fr.sakemaer.relais.shared.ui.screens.SharedQrWorkspacePane
import fr.sakemaer.relais.shared.ui.screens.SharedSettingsWorkspace
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination

@Composable
internal fun DesktopOverlayPane(
    state: DesktopUiState,
    controller: DesktopAppController,
    isSideInspector: Boolean,
    onOpenVideo: (SharedMessage) -> Unit = {},
) {
    val navState = state.navState
    val closeOverlay = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.None)) }
    when (val ov = navState.overlay) {
        RelaisOverlayDestination.None -> Unit
        is RelaisOverlayDestination.Qr -> SharedQrWorkspacePane(
            displayName = state.runtime.displayName.ifBlank { "Relais" },
            lxmfDestHex = state.runtime.lxmfDestHex,
            publicKeyHex = state.runtime.publicKeyHex,
            initialTab = ov.initialTab,
            onCopyUri = { controller.platform.copyToClipboard(it); controller.showToast("Link copied") },
            onSaveQrPng = { uri ->
                val target = controller.platform.pickSaveFile("relais-qr.png", "Save QR PNG") ?: return@SharedQrWorkspacePane
                controller.media.renderQrPngBytes(uri)?.let { target.writeBytes(it); controller.showToast("QR PNG saved") }
            },
            onPickQrImage = {
                val file = controller.platform.pickOpenFile("Open QR PNG/JPG") ?: return@SharedQrWorkspacePane null
                controller.media.decodeQrFromImageFile(file)
            },
            onConfirmAddScanned = { parsed ->
                val dest = controller.addScannedContact(parsed)
                controller.openConversation(dest, false)
            },
            onInvalidQr = { controller.showToast("Invalid QR / lxma:// URI") },
        )
        is RelaisOverlayDestination.ContactsPicker -> SharedContactsPickerPane(
            contacts = state.trustedContacts,
            forCallOnly = ov.forCall,
            useTrailingCloseButton = true,
            onSelectSelfNote = if (!ov.forCall) { { controller.openConversation(SharedConstants.SELF_NOTE_ID, false) } } else null,
            onSelectContact = { c -> if (ov.forCall) controller.startCall(c.destHash) else controller.openConversation(c.destHash, false) },
            onNewGroup = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.CreateGroup)) },
            onScanQr = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.Qr(1))) },
            onShowMyQr = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.Qr(0))) },
            onClose = closeOverlay,
        )
        RelaisOverlayDestination.CreateGroup -> SharedCreateGroupPane(
            trustedContacts = state.trustedContacts,
            useTrailingCloseButton = true,
            onCreateGroup = controller::createGroup,
            onClose = closeOverlay,
        )
        RelaisOverlayDestination.Requests -> SharedMessageRequestsPane(
            requests = state.pendingRequests,
            useTrailingCloseButton = true,
            onAccept = controller::acceptRequest,
            onDelete = controller::deleteRequest,
            onBlock = controller::blockContact,
            onClose = closeOverlay,
        )
        RelaisOverlayDestination.ArchivedChats -> SharedArchivedChatsPane(
            items = state.archivedChats,
            useTrailingCloseButton = true,
            onOpenConversation = controller::openConversation,
            onUnarchive = { controller.togglePref(it.id, "archived", false) },
            onClose = closeOverlay,
        )
        is RelaisOverlayDestination.ContactProfile -> {
            val c = (state.trustedContacts + state.pendingContacts + state.blockedContacts).firstOrNull {
                it.destHash.equals(ov.destHash, true)
            } ?: return
            val profileMeta = remember(c.destHash, state.runtime.inboundMessageSeq, state.activeMessages.size, state.announces) {
                controller.loadContactProfileMeta(c.destHash)
            }
            val copiedToast = tr("contact_address_copied")
            val introSentToast = tr("contact_introduce_sent")
            SharedContactProfilePane(
                contact = c,
                trustedContacts = state.trustedContacts,
                useTrailingCloseButton = true,
                onRename = { controller.renameContact(c.destHash, it) },
                onClearCustomName = { controller.renameContact(c.destHash, "") },
                onCopyHash = { controller.platform.copyToClipboard(c.destHash); controller.showToast(copiedToast) },
                onStartCall = { controller.startCall(c.destHash) },
                onSeeTelemetry = { controller.openTelemetry(c.destHash) },
                onOpenSharedMedia = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.SharedMedia(c.destHash, false))) },
                onIntroduceTo = { otherDest, note -> controller.introduce(c.destHash, otherDest, note); controller.showToast(introSentToast) },
                onAddToContacts = if (!c.isTrusted && !c.isBlocked) { { controller.acceptRequest(c.destHash) } } else null,
                onBlockContact = { controller.blockContact(c.destHash) },
                onDeleteContact = {
                    controller.deleteRequest(c.destHash)
                    controller.updateNavState(navState.copy(activeConversation = null, overlay = RelaisOverlayDestination.None))
                },
                onClose = closeOverlay,
                announcedNameOverride = profileMeta.latestAnnouncedName,
                sharedMediaCount = profileMeta.sharedMediaCount,
                hasTelemetry = profileMeta.hasTelemetry,
                isTelemetryLiveNow = profileMeta.isTelemetryLiveNow,
                mediaProfile = controller.resolveContactMediaProfile(c.destHash),
            )
        }
        is RelaisOverlayDestination.GroupInfo -> {
            val conv = state.chats.plus(state.archivedChats).firstOrNull { it.id.equals(ov.groupId, true) } ?: return
            SharedGroupInfoPane(
                group = SharedGroup(ov.groupId, conv.title),
                members = state.activeGroupMembers,
                myDestHex = state.runtime.lxmfDestHex,
                trustedContacts = state.trustedContacts,
                useTrailingCloseButton = true,
                onRenameGroup = { controller.renameGroup(ov.groupId, it) },
                onAddContactToGroup = { controller.addMemberToGroup(ov.groupId, it) },
                onAddMemberToContacts = { m -> controller.addContact(m.memberDestHash, m.displayName, pk = m.publicKeyHex) },
                onLeaveGroup = { controller.leaveGroup(ov.groupId) },
                onClose = closeOverlay,
            )
        }
        is RelaisOverlayDestination.SharedMedia -> {
            val c = state.trustedContacts.firstOrNull { it.destHash.equals(ov.targetId, true) }
            SharedMediaGalleryPane(
                contactName = if (ov.isSelfNote) "Notes" else c?.displayName ?: ov.targetId.take(8),
                messages = state.activeMessages,
                isSelfNote = ov.isSelfNote,
                imageLoader = controller.media::loadVaultImageBitmap,
                onOpenImage = { controller.setLightbox(it) },
                onOpenAttachment = { m ->
                    if (m.kind == SharedMessageKind.VIDEO) onOpenVideo(m)
                    else controller.openVaultFileExternally(m)
                },
                onSaveAttachment = { m -> controller.platform.pickSaveFile(m.attachmentName.ifBlank { "file" })?.let { controller.saveVaultFileTo(m, it) } },
                onBackToProfile = {
                    controller.updateNavState(navState.copy(overlay = if (ov.isSelfNote) RelaisOverlayDestination.None else RelaisOverlayDestination.ContactProfile(ov.targetId)))
                },
                onClosePanel = if (isSideInspector) closeOverlay else null,
            )
        }
        is RelaisOverlayDestination.Settings -> SharedSettingsWorkspace(
            subRoute = ov.sub,
            settings = state.settings,
            hasEnabledLoraInterface = state.interfaces.any {
                it.enabled && fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.isLoraInterfaceType(it.type, it.id)
            },
            lxmfDestHex = state.runtime.lxmfDestHex,
            blockedContacts = state.blockedContacts,
            onNavigateSub = { sub -> controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.Settings(sub))) },
            onSaveDisplayName = controller::saveDisplayName,
            onCopyAddress = { controller.platform.copyToClipboard(it); controller.showToast("Copied") },
            onOpenMyQr = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.Qr(0))) },
            onChangeTheme = controller::setTheme,
            onSelectMediaQuality = controller::setMediaQualityMode,
            onToggleUnknownMessages = { controller.setPrivacy("allow_unknown_messages", it) },
            onToggleUnknownCalls = { controller.setPrivacy("allow_unknown_calls", it) },
            onToggleTyping = { controller.setPrivacy("typing_indicators_enabled", it) },
            onUnblockContact = controller::unblockContact,
            onExportBackup = { pass ->
                controller.platform.pickSaveFile("relais-backup.relaisbackup", "Export Backup")?.let { controller.exportBackup(pass, it) }
            },
            onImportBackup = { pass ->
                controller.platform.pickOpenFile("Import Backup")?.let { controller.importBackup(pass, it) }
            },
            onOpenAdvanced = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.Advanced())) },
        )
        is RelaisOverlayDestination.Advanced -> SharedAdvancedWorkspace(
            subRoute = ov.sub,
            runtime = state.runtime,
            interfaces = state.interfaces,
            announces = state.announces,
            defaultProfile = state.settings.defaultCallProfile,
            mediaQualityMode = state.settings.mediaQualityMode,
            nomadBookmarks = state.nomadBookmarks,
            nomadMarkup = state.nomadMarkup,
            propagationMode = state.settings.propagationMode,
            manualPropagationNodeHex = state.settings.selectedPropagationNodeHex,
            propagationAnnounces = state.propagationAnnounces,
            onNavigateSub = { sub -> controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.Advanced(sub))) },
            onCloseToSettings = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.Settings())) },
            onToggleInterface = controller::toggleInterface,
            onSwitchMediaQualityToAuto = { controller.setMediaQualityMode(fr.sakemaer.relais.features.media.domain.MediaQualityMode.AUTO) },
            onSaveTcpInterface = controller::saveTcpInterface,
            onDeleteInterface = controller::deleteInterface,
            onSetPropagationConfig = controller::setPropagationConfig,
            onSyncPropagationNow = controller::syncPropagation,
            onAnnounceNow = controller::announceNow,
            onAddAnnounceAsContact = { ann ->
                controller.addContact(ann.destHash, ann.displayName.ifBlank { ann.destHash.take(8) }, ann.identityHash, ann.publicKeyHex)
                controller.showToast("Added contact")
            },
            onSelectCallProfile = controller::selectCallProfile,
            onCopyText = { controller.platform.copyToClipboard(it); controller.showToast("Copied") },
            onFetchNomadPage = controller::fetchNomad,
        )
    }
}
