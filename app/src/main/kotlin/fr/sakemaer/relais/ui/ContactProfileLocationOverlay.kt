package fr.sakemaer.relais.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.contacts.presentation.ContactProfileScreen
import fr.sakemaer.relais.features.contacts.presentation.ContactProfileViewModel
import fr.sakemaer.relais.features.location.data.AndroidLocationProvider
import fr.sakemaer.relais.features.location.data.LiveLocationCoordinator
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.location.domain.policy.LocationFixQualityPolicy
import fr.sakemaer.relais.features.location.presentation.ContactLocationMapDialog
import fr.sakemaer.relais.features.location.presentation.LocationPickerSheet
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.service.RelaisNodeService
import fr.sakemaer.relais.service.RelaisOutboundGateway
import fr.sakemaer.relais.ui.navigation.LocalRelaisAnimatedVisibilityScope
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@Composable
fun ContactProfileLocationOverlay(
    context: Context,
    contactDestHash: String,
    activityBridge: RelaisActivityBridge,
    permissionEpoch: Int,
    onNavigateOverlay: (RelaisOverlayDestination) -> Unit,
    onClearConv: () -> Unit,
    onDeleteRequest: (String) -> Unit,
    onBlockContact: (String) -> Unit,
    onIntroduceTwoContacts: (String, String, String) -> Unit,
    onStartCall: (destHash: String, label: String) -> Unit,
    trustedContacts: List<ContactModel> = emptyList(),
    isSideInspectorPanel: Boolean = false,
    viewModel: ContactProfileViewModel = koinViewModel(),
) {
    val scope = rememberCoroutineScope()
    val outboundGateway: RelaisOutboundGateway = koinInject()
    val locationProvider: AndroidLocationProvider = koinInject()
    val liveLocationCoordinator: LiveLocationCoordinator = koinInject()
    val isUnderlayPreview = LocalRelaisAnimatedVisibilityScope.current == null

    DisposableEffect(contactDestHash) {
        viewModel.select(contactDestHash)
        onDispose { viewModel.clearSelection() }
    }

    LaunchedEffect(contactDestHash, isUnderlayPreview) {
        if (!isUnderlayPreview) {
            viewModel.requestPeerTelemetry(contactDestHash)
        }
    }

    val cleanDest = contactDestHash.trim().lowercase()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isStateCurrent = uiState.targetDestHash.equals(cleanDest, ignoreCase = true)
    val initialContact = remember(cleanDest, trustedContacts) {
        trustedContacts.firstOrNull { it.destHash.equals(cleanDest, ignoreCase = true) }
    }
    var lastKnownContact by remember(cleanDest) { mutableStateOf(initialContact) }
    val liveContact = if (isStateCurrent) uiState.contact else null
    if (liveContact != null && lastKnownContact != liveContact) {
        lastKnownContact = liveContact
    }
    val contact = liveContact
        ?: lastKnownContact
        ?: if (isStateCurrent && uiState.contactLoaded) {
            ContactModel(
                destHash = cleanDest,
                displayName = cleanDest.take(8),
                avatarPath = "",
                identityHash = "",
                publicKeyHex = "",
                trustLevel = ContactTrustLevel.REQUEST_PENDING,
                verifiedAtMs = 0L,
                createdAtMs = 0L,
                updatedAtMs = 0L,
                supportsReadReceipts = false,
                announcedName = cleanDest.take(8),
                customName = "",
            )
        } else {
            null
        }
    if (contact == null) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
        return
    }

    var showContactLocationMap by remember(contact.destHash) { mutableStateOf(false) }
    var showLocationPicker by remember(contact.destHash) { mutableStateOf(false) }
    var liveSessionEpoch by remember(contact.destHash) { mutableIntStateOf(0) }
    var previewLat by remember { mutableStateOf<Double?>(null) }
    var previewLon by remember { mutableStateOf<Double?>(null) }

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

    val nowMs = System.currentTimeMillis()
    var lastLoadedTelemetry by remember(cleanDest) { mutableStateOf<ContactTelemetryOverview?>(null) }
    if (isStateCurrent && uiState.telemetryLoaded && lastLoadedTelemetry != uiState.contactTelemetry) {
        lastLoadedTelemetry = uiState.contactTelemetry
    }
    val rawTelemetry = when {
        isStateCurrent && uiState.telemetryLoaded -> uiState.contactTelemetry
        lastLoadedTelemetry != null -> lastLoadedTelemetry!!
        else -> ContactTelemetryOverview()
    }
    val contactTelemetry = rawTelemetry.activeWithinWindowAt(nowMs)
    val isTelemetryLoaded = (isStateCurrent && uiState.telemetryLoaded) || lastLoadedTelemetry != null
    val activeOutboundLiveSession = if (isStateCurrent) uiState.activeOutboundLiveSession else null
    val sharedMediaCount = if (isStateCurrent) uiState.sharedMediaCount else 0
    val latestAnnouncedName = if (isStateCurrent) uiState.latestAnnouncedName else null
    val otherTrustedContacts = (if (isStateCurrent && uiState.trustedContacts.isNotEmpty()) uiState.trustedContacts else trustedContacts)
        .filter { !it.destHash.equals(contact.destHash, ignoreCase = true) }

    ContactProfileScreen(
        contact = contact,
        otherTrustedContacts = otherTrustedContacts,
        hasTelemetry = contactTelemetry.hasAnyTelemetry,
        isTelemetryLiveNow = contactTelemetry.isActivelyLiveAt(nowMs),
        activeOutboundLiveSession = activeOutboundLiveSession,
        announcedNameOverride = latestAnnouncedName,
        sharedMediaCount = sharedMediaCount,
        onCall = { onStartCall(contact.destHash, contact.displayName) },
        onRename = { newName -> viewModel.rename(contact.destHash, newName) },
        onClearCustomName = { viewModel.clearCustomName(contact.destHash) },
        onShareLocation = { showLocationPicker = true },
        onStopLiveLocation = {
            scope.launch(Dispatchers.IO) {
                liveLocationCoordinator.stopSharing(contact.destHash)
                RelaisNodeService.sendAction(context, RelaisNodeService.ACTION_REFRESH_LIVE_LOCATION)
                liveSessionEpoch++
            }
        },
        onViewTelemetry = {
            if (isStateCurrent && uiState.telemetryLoaded) {
                viewModel.refreshTelemetry()
            }
            showContactLocationMap = true
        },
        onOpenSharedMedia = { onNavigateOverlay(RelaisOverlayDestination.SharedMedia(contact.destHash, isSelfNote = false)) },
        onIntroduceTo = { other, note -> onIntroduceTwoContacts(contact.destHash, other, note) },
        onBlock = {
            scope.launch(Dispatchers.IO) { onBlockContact(contact.destHash) }
            onNavigateOverlay(RelaisOverlayDestination.None)
            onClearConv()
        },
        onDelete = {
            scope.launch(Dispatchers.IO) { onDeleteRequest(contact.destHash) }
            onNavigateOverlay(RelaisOverlayDestination.None)
            onClearConv()
        },
        onBack = { onNavigateOverlay(RelaisOverlayDestination.None) },
        useTrailingCloseButton = isSideInspectorPanel,
    )

    if (showContactLocationMap) {
        ContactLocationMapDialog(
            contactName = contact.displayName,
            overview = contactTelemetry,
            isLoading = !isTelemetryLoaded,
            onRefreshLocation = {
                outboundGateway.requestPeerTelemetry(contact.destHash, force = true)
                Toast.makeText(
                    context,
                    context.getString(R.string.telemetry_request_sent_toast, contact.displayName),
                    Toast.LENGTH_SHORT,
                ).show()
            },
            onDismiss = { showContactLocationMap = false },
        )
    }

    if (showLocationPicker) {
        @Suppress("UNUSED_EXPRESSION")
        permissionEpoch
        @Suppress("UNUSED_EXPRESSION")
        liveSessionEpoch
        val currentInterval = if (isStateCurrent) uiState.liveLocationInterval else LiveLocationInterval.ONE_MIN
        val intervalRes = when (currentInterval) {
            LiveLocationInterval.THIRTY_SEC -> R.string.location_interval_30s
            LiveLocationInterval.ONE_MIN -> R.string.location_interval_1m
            LiveLocationInterval.FIVE_MIN -> R.string.location_interval_5m
            LiveLocationInterval.FIFTEEN_MIN -> R.string.location_interval_15m
            LiveLocationInterval.THIRTY_MIN -> R.string.location_interval_30m
        }
        LocationPickerSheet(
            hasLocationPermission = locationProvider.hasFineOrCoarsePermission(),
            hasBackgroundPermission = locationProvider.hasBackgroundPermission(),
            currentLat = previewLat,
            currentLon = previewLon,
            liveIntervalLabel = stringResource(intervalRes),
            hasActiveLiveSession = activeOutboundLiveSession != null,
            onStopLiveSharing = {
                scope.launch(Dispatchers.IO) {
                    liveLocationCoordinator.stopSharing(contact.destHash)
                    RelaisNodeService.sendAction(context, RelaisNodeService.ACTION_REFRESH_LIVE_LOCATION)
                    liveSessionEpoch++
                }
            },
            onRequestLocationPermission = { activityBridge.onRequestLocationPermission {} },
            onRequestBackgroundPermission = activityBridge.onRequestBackgroundLocationPermission,
            onSendCurrentPin = { lat, lon ->
                showLocationPicker = false
                scope.launch(Dispatchers.IO) {
                    val fresh = locationProvider.fetchFreshLocation(
                        timeoutMs = 4_000L,
                        maxAccuracyM = LocationFixQualityPolicy.MAX_PIN_ACCURACY_M,
                        maxAgeMs = LocationFixQualityPolicy.MAX_PIN_FIX_AGE_MS,
                    )
                    val (battPct, battChg) = locationProvider.readBatteryStatus()
                    outboundGateway.sendLocationPin(
                        conversationId = contact.destHash,
                        isGroup = false,
                        tel = LxmfTelemetryCodec.LocationTelemetry(
                            latitude = fresh?.latitude ?: lat,
                            longitude = fresh?.longitude ?: lon,
                            altitudeM = fresh?.altitude ?: 0.0,
                            speedMps = (fresh?.speed ?: 0f).toDouble(),
                            bearingDeg = (fresh?.bearing ?: 0f).toDouble(),
                            accuracyM = (fresh?.accuracy ?: 0f).toDouble(),
                            fixTimestampSec = System.currentTimeMillis() / 1000L,
                            batteryPercent = battPct,
                            batteryCharging = battChg,
                        ),
                    )
                }
            },
            onStartLiveSharing = { duration ->
                showLocationPicker = false
                scope.launch(Dispatchers.IO) {
                    liveLocationCoordinator.startSharing(contact.destHash, isGroup = false, duration = duration)
                    RelaisNodeService.sendAction(context, RelaisNodeService.ACTION_REFRESH_LIVE_LOCATION)
                    liveSessionEpoch++
                }
            },
            onDismiss = { showLocationPicker = false },
        )
    }
}
