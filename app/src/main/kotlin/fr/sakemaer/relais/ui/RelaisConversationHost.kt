package fr.sakemaer.relais.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.sakemaer.relais.R
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.data.db.RelaisVault
import fr.sakemaer.relais.features.contacts.domain.usecase.AddOrUpdateContactUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.ShareContactCardUseCase
import fr.sakemaer.relais.features.location.data.AndroidLocationProvider
import fr.sakemaer.relais.features.location.data.LiveLocationCoordinator
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.location.domain.policy.LocationFixQualityPolicy
import fr.sakemaer.relais.features.location.presentation.LocationFullScreenMapDialog
import fr.sakemaer.relais.features.location.presentation.LocationPickerSheet
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.messaging.domain.ConversationHeaderTitlePolicy
import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.presentation.ConversationScreen
import fr.sakemaer.relais.features.messaging.presentation.ConversationUiState
import fr.sakemaer.relais.features.messaging.presentation.ConversationViewModel
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.reticulum.media.OpusVoiceNoteCodec
import fr.sakemaer.relais.service.RelaisNodeService
import fr.sakemaer.relais.service.RelaisOutboundGateway
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.shared.ui.components.SharedPendingAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@Composable
fun RelaisConversationHost(
    conversationId: String,
    isGroup: Boolean,
    activityBridge: RelaisActivityBridge,
    isPreparingMedia: Boolean,
    permissionEpoch: Int,
    openLocationPickerOnLaunch: Boolean = false,
    onConsumeOpenLocationPicker: () -> Unit = {},
    onCopyText: (String, String) -> Unit,
    onStartCall: (destHash: String, label: String) -> Unit,
    onOpenHeaderInfo: () -> Unit,
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    initialTitle: String? = null,
    viewModel: ConversationViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault: RelaisVault = koinInject()
    val db: RelaisDatabase = koinInject()
    val attachmentReader: AttachmentContentReader = koinInject()
    val outboundGateway: RelaisOutboundGateway = koinInject()
    val locationProvider: AndroidLocationProvider = koinInject()
    val liveLocationCoordinator: LiveLocationCoordinator = koinInject()
    val addContactUseCase: AddOrUpdateContactUseCase = koinInject()
    val shareContactCardUseCase: ShareContactCardUseCase = koinInject()

    DisposableEffect(conversationId, isGroup) {
        viewModel.select(conversationId, isGroup)
        onDispose { viewModel.clearSelection() }
    }

    val rawState by viewModel.uiState.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val pendingAttachments by PendingAndroidAttachmentStore.byConversation.collectAsStateWithLifecycle()
    val preparingConvs by PendingAndroidAttachmentStore.preparingConversations.collectAsStateWithLifecycle()
    val cleanConvId = conversationId.trim()
    val stagedAtt = pendingAttachments[cleanConvId.lowercase()]
    LaunchedEffect(cleanConvId, stagedAtt) {
        PendingAndroidAttachmentStore.consumePrefillDraft(cleanConvId)?.let { viewModel.updateDraft(conversationId, it) }
    }
    val isStateCurrent = rawState.conversationId.equals(cleanConvId, ignoreCase = true) && rawState.isGroup == isGroup
    val uiState = if (isStateCurrent) {
        rawState
    } else {
        ConversationUiState(
            conversationId = cleanConvId,
            isGroup = isGroup,
            myDestHash = rawState.myDestHash,
            trustedContacts = rawState.trustedContacts,
        )
    }

    var isRecordingVoice by remember(conversationId) { mutableStateOf(false) }
    val voiceRecorder = remember(conversationId) { OpusVoiceNoteCodec.RecorderSession() }
    var showLocationPicker by remember(conversationId) { mutableStateOf(false) }
    var showShareContactDialog by remember(conversationId) { mutableStateOf(false) }
    var mapViewerArgs by remember(conversationId) { mutableStateOf<Triple<Double, Double, Boolean>?>(null) }
    var forwardMsg by remember(conversationId) { mutableStateOf<fr.sakemaer.relais.features.messaging.domain.model.MessageModel?>(null) }
    var previewLat by remember(conversationId) { mutableStateOf<Double?>(null) }
    var previewLon by remember(conversationId) { mutableStateOf<Double?>(null) }

    DisposableEffect(conversationId) {
        onDispose {
            voiceRecorder.cancel()
            viewModel.notifyTypingActivity(conversationId, isGroup, null)
        }
    }

    LaunchedEffect(openLocationPickerOnLaunch) {
        if (openLocationPickerOnLaunch) {
            showLocationPicker = true
            onConsumeOpenLocationPicker()
        }
    }

    val trustedContacts = uiState.trustedContacts
    val trustedDests = remember(trustedContacts) {
        trustedContacts.map { it.destHash.lowercase() }.toSet()
    }
    val senderNames = remember(conversationId, isGroup, trustedContacts, uiState.groupMembers, uiState.directContact) {
        buildMap {
            trustedContacts.forEach { put(it.destHash.lowercase(), it.displayName) }
            if (isGroup) {
                uiState.groupMembers.forEach { m ->
                    putIfAbsent(m.memberDestHash.lowercase(), m.displayName)
                }
            } else {
                uiState.directContact?.let { put(it.destHash.lowercase(), it.displayName) }
            }
        }
    }
    val isSelfNote = !isGroup && SelfNoteConversation.isSelfNote(conversationId)
    val runtime by RelaisRuntimeState.snapshot.collectAsStateWithLifecycle()
    val (callActionsEnabled, activeCallBanner) = remember(
        context, runtime, conversationId, isGroup, isSelfNote, uiState.directContact?.identityHash,
    ) {
        resolveConversationCallUi(
            context = context, runtime = runtime, conversationId = conversationId, isGroup = isGroup,
            isSelfNote = isSelfNote, contactIdentityHash = uiState.directContact?.identityHash.orEmpty(),
        )
    }
    val selfNoteLabel = stringResource(R.string.self_note_title)
    val resolvedHeaderName = if (isGroup) uiState.group?.name else uiState.directContact?.displayName ?: trustedContacts.firstOrNull { it.destHash.equals(cleanConvId, true) }?.displayName
    val title = remember(conversationId, isGroup, isSelfNote, selfNoteLabel, resolvedHeaderName, initialTitle, isStateCurrent) {
        ConversationHeaderTitlePolicy.resolveTitle(conversationId, isSelfNote, selfNoteLabel, resolvedHeaderName, initialTitle, isStateCurrent)
    }
    val messages = uiState.messages
    val typingSummary = remember(
        uiState.typingIndicatorsEnabled,
        uiState.activeTypers,
        isGroup,
        senderNames,
    ) {
        if (!uiState.typingIndicatorsEnabled) {
            null
        } else {
            TypingIndicatorPolicy.summarizeActiveTypers(uiState.activeTypers, isGroup) { senderHash ->
                val clean = senderHash.lowercase()
                senderNames[clean] ?: clean.take(8)
            }
        }
    }
    val peerSupportsReadReceipts = !isGroup && !isSelfNote && (uiState.directContact?.supportsReadReceipts == true)
    val unreadIncomingCount = remember(messages) { messages.count { !it.outgoing && it.readAtMs == 0L } }
    val latestUnreadHash = remember(messages) {
        messages.firstOrNull { !it.outgoing && it.readAtMs == 0L }?.messageHash.orEmpty()
    }

    LaunchedEffect(isStateCurrent, conversationId, unreadIncomingCount, latestUnreadHash) {
        if (isStateCurrent) {
            viewModel.markConversationRead(conversationId, isGroup, isSelfNote)
        }
    }

    LaunchedEffect(showLocationPicker, permissionEpoch) {
        if (showLocationPicker && locationProvider.hasFineOrCoarsePermission()) {
            locationProvider.lastKnownBestLocation()?.let {
                previewLat = it.latitude
                previewLon = it.longitude
            }
            withContext(Dispatchers.IO) {
                locationProvider.fetchFreshLocation(
                    timeoutMs = 6_000L,
                    maxAccuracyM = LocationFixQualityPolicy.MAX_PIN_ACCURACY_M,
                    maxAgeMs = LocationFixQualityPolicy.MAX_PIN_FIX_AGE_MS,
                )
            }?.let {
                previewLat = it.latitude
                previewLon = it.longitude
            }
        }
    }

    ConversationScreen(
        conversationId = conversationId,
        title = title,
        isGroup = isGroup,
        myDestHash = uiState.myDestHash,
        messages = messages,
        callEvents = uiState.callEvents,
        reactionsByMessage = uiState.reactionsByMessage,
        uploadProgressByMessage = uiState.uploadProgressByMessage,
        senderNames = senderNames,
        trustedDests = trustedDests,
        isSharingLiveLocation = uiState.activeLiveSession != null,
        isPreparingMedia = isPreparingMedia || cleanConvId.lowercase() in preparingConvs,
        isRecordingVoice = isRecordingVoice,
        peerSupportsReadReceipts = peerSupportsReadReceipts,
        isSelfNote = isSelfNote,
        peerRoute = uiState.peerRoute,
        effectiveMediaProfile = uiState.effectiveMediaProfile,
        typingSummary = typingSummary,
        attachmentReader = attachmentReader,
        draft = uiState.draft,
        onDraftChange = { viewModel.updateDraft(conversationId, it) },
        pendingAttachment = stagedAtt?.let { SharedPendingAttachment(it.display, it.previewBitmap) },
        onRemovePendingAttachment = { PendingAndroidAttachmentStore.remove(conversationId) },
        onLocalTypingActivity = { act -> viewModel.notifyTypingActivity(conversationId, isGroup, act) },
        onSendText = { body, replyHash, replyQuote ->
            val sentStaged = PendingAndroidAttachmentStore.dispatchIfStaged(scope, context, conversationId, isGroup, body, replyHash, replyQuote, db, outboundGateway)
            if (!sentStaged && body.isNotBlank()) viewModel.sendText(conversationId, isGroup, body, replyHash, replyQuote)
        },
        onToggleReaction = { targetHash, emoji, currentlyMine ->
            viewModel.toggleReaction(conversationId, isGroup, targetHash, emoji, currentlyMine)
        },
        onStartVoiceRecord = {
            val started = if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                activityBridge.onRequestRecordAudioPermission {
                    if (voiceRecorder.start()) {
                        isRecordingVoice = true
                        viewModel.notifyTypingActivity(conversationId, isGroup, TypingKind.VOICE)
                    }
                }
                false
            } else {
                voiceRecorder.start()
            }
            if (started) {
                isRecordingVoice = true
                viewModel.notifyTypingActivity(conversationId, isGroup, TypingKind.VOICE)
            }
        },
        onStopVoiceRecord = { cancelled ->
            val durationMs = voiceRecorder.elapsedMs()
            isRecordingVoice = false
            if (cancelled) {
                voiceRecorder.cancel()
                viewModel.notifyTypingActivity(conversationId, isGroup, null)
            } else {
                scope.launch(Dispatchers.IO) {
                    val encoded = voiceRecorder.stopAndEncode() ?: return@launch
                    val bytes = encoded.second
                    val storedPath = vault.attachments.storeBytes("ogg", bytes) ?: return@launch
                    outboundGateway.sendMediaMessage(
                        conversationId = conversationId,
                        isGroup = isGroup,
                        kind = MessageKind.AUDIO,
                        attachmentPath = storedPath,
                        attachmentMime = "audio/ogg",
                        attachmentName = "voice.ogg",
                        attachmentSizeBytes = bytes.size.toLong(),
                        mediaDurationMs = durationMs.coerceAtLeast(500L),
                    )
                }
            }
        },
        onPickPhotoOrVideo = { activityBridge.onPickPhotoOrVideo(conversationId, isGroup, uiState.effectiveMediaProfile.videoEnabled) },
        onTakePhoto = { activityBridge.onTakePhoto(conversationId, isGroup) },
        onPickFile = { activityBridge.onPickFile(conversationId, isGroup) },
        onOpenLocationPicker = { showLocationPicker = true },
        onOpenShareContactPicker = { showShareContactDialog = true },
        onOpenLocationViewer = { lat, lon, isLive -> mapViewerArgs = Triple(lat, lon, isLive) },
        onAddSharedContact = { dest, name, pk ->
            scope.launch(Dispatchers.IO) {
                addContactUseCase.executeDirect(dest, name, pk.takeIf { it.isNotBlank() })
            }
        },
        onSaveMediaToDevice = { msg ->
            scope.launch {
                val isVisual = MessageAttachmentPolicy.isDisplayableImage(
                    msg.messageKind,
                    msg.attachmentName,
                    msg.attachmentMime,
                ) || msg.messageKind == MessageContentKind.VIDEO
                val ok = attachmentReader.saveToDevice(
                    attachmentPath = msg.attachmentPath,
                    fileName = msg.attachmentName,
                    mimeType = msg.attachmentMime,
                    isImageOrVideo = isVisual,
                )
                val textRes = if (ok) R.string.media_saved else R.string.media_save_failed
                Toast.makeText(context, context.getString(textRes), Toast.LENGTH_SHORT).show()
            }
        },
        onOpenFile = { msg ->
            scope.launch {
                attachmentReader.openAttachment(msg.attachmentPath, msg.attachmentName, msg.attachmentMime)
            }
        },
        onDeleteMessage = { msg -> viewModel.deleteMessage(msg.messageHash) },
        onCopyText = { text -> onCopyText(text, context.getString(R.string.action_copy)) },
        onOpenUrl = { url -> RelaisMediaPickerHelper.openExternalUrl(context, url) },
        onStartCall = if (!isGroup && !isSelfNote) { { onStartCall(conversationId, title) } } else null,
        onStartVideoCall = if (!isGroup && !isSelfNote) { { activityBridge.onStartVideoCall(conversationId, title) } } else null,
        callActionsEnabled = callActionsEnabled,
        activeCallBanner = activeCallBanner,
        onOpenHeaderInfo = onOpenHeaderInfo,
        onBack = onBack,
        showBackButton = showBackButton,
        onCancelUpload = { msg -> scope.launch(Dispatchers.IO) { outboundGateway.cancelOutboundUpload(msg.messageHash) } },
        onRetryMessage = { msg -> scope.launch(Dispatchers.IO) { outboundGateway.retryFailedMessage(msg.messageHash) } },
        onForwardMessage = { forwardMsg = it },
    )

    if (showLocationPicker) {
        @Suppress("UNUSED_EXPRESSION")
        permissionEpoch
        val intervalRes = when (uiState.liveLocationInterval) {
            LiveLocationInterval.ONE_MIN -> R.string.location_interval_1m
            LiveLocationInterval.FIVE_MIN -> R.string.location_interval_5m
            LiveLocationInterval.TEN_MIN -> R.string.location_interval_10m
            LiveLocationInterval.FIFTEEN_MIN -> R.string.location_interval_15m
            LiveLocationInterval.THIRTY_MIN -> R.string.location_interval_30m
        }
        LocationPickerSheet(
            hasLocationPermission = locationProvider.hasFineOrCoarsePermission(),
            hasBackgroundPermission = locationProvider.hasBackgroundPermission(),
            currentLat = previewLat,
            currentLon = previewLon,
            liveIntervalLabel = stringResource(intervalRes),
            hasActiveLiveSession = uiState.activeLiveSession != null,
            allowLiveSharing = !isSelfNote,
            onStopLiveSharing = {
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    liveLocationCoordinator.stopSharing(conversationId)
                    RelaisNodeService.sendAction(context, RelaisNodeService.ACTION_REFRESH_LIVE_LOCATION)
                }
            },
            onRequestLocationPermission = { activityBridge.onRequestLocationPermission {} },
            onRequestBackgroundPermission = activityBridge.onRequestBackgroundLocationPermission,
            onSendCurrentPin = { lat, lon ->
                showLocationPicker = false
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val fresh = locationProvider.fetchFreshLocation(4_000L, LocationFixQualityPolicy.MAX_PIN_ACCURACY_M, LocationFixQualityPolicy.MAX_PIN_FIX_AGE_MS)
                    val (battPct, battChg) = locationProvider.readBatteryStatus()
                    outboundGateway.sendLocationPin(conversationId, isGroup, LxmfTelemetryCodec.LocationTelemetry(fresh?.latitude ?: lat, fresh?.longitude ?: lon, fresh?.altitude ?: 0.0, (fresh?.speed ?: 0f).toDouble(), (fresh?.bearing ?: 0f).toDouble(), (fresh?.accuracy ?: 0f).toDouble(), System.currentTimeMillis() / 1000L, battPct, battChg))
                }
            },
            onStartLiveSharing = { duration ->
                showLocationPicker = false
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    liveLocationCoordinator.startSharing(conversationId, isGroup, duration)
                    RelaisNodeService.sendAction(context, RelaisNodeService.ACTION_REFRESH_LIVE_LOCATION)
                }
            },
            onDismiss = { showLocationPicker = false },
        )
    }

    if (showShareContactDialog) {
        ShareContactPickerDialog(
            conversationId = conversationId, trustedContacts = trustedContacts,
            onSelectContact = { destHash -> showShareContactDialog = false; scope.launch(kotlinx.coroutines.Dispatchers.IO) { shareContactCardUseCase.execute(conversationId, destHash) } },
            onDismiss = { showShareContactDialog = false },
        )
    }

    mapViewerArgs?.let { (lat, lon, isLive) ->
        LocationFullScreenMapDialog(label = title, latitude = lat, longitude = lon, isLive = isLive, onDismiss = { mapViewerArgs = null })
    }

    forwardMsg?.let { msg ->
        RelaisForwardDialogHost(
            message = msg, trustedContacts = trustedContacts, groups = groups,
            onForwardToTargets = { targets, onDone -> viewModel.forwardMessage(msg.messageHash, targets, onDone) },
            onDismiss = { forwardMsg = null },
        )
    }
}
