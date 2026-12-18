package fr.sakemaer.relais.data.repository

import android.content.Context
import fr.sakemaer.relais.data.db.ContactTelemetryDao
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.data.mapper.toDb
import fr.sakemaer.relais.data.mapper.toDomain
import fr.sakemaer.relais.features.advanced.domain.model.AnnounceModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceStatusModel
import fr.sakemaer.relais.features.calls.domain.model.CallHistoryModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrackBuilder
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryParser
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.location.domain.usecase.ManageLiveLocationSessionUseCase
import fr.sakemaer.relais.features.settings.domain.model.AppSettingsSnapshot
import fr.sakemaer.relais.features.settings.domain.repository.NomadPageResult
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.nomad.NomadNetClient
import fr.sakemaer.relais.service.RelaisNodeEngineCoordinator
import fr.sakemaer.relais.service.RelaisNodeService
import fr.sakemaer.relais.service.RelaisOutboundGateway
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.service.RelaisTypingStateStore
import fr.sakemaer.relais.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class RelaisProfileAndSettingsQueryRepository(
    private val appContext: Context,
    private val db: RelaisDatabase,
    private val identityDao: IdentityAndSettingsDao,
    private val contactsDao: ContactsAndGroupsDao,
    private val networkDao: NetworkAndCallsDao,
    private val telemetryDao: ContactTelemetryDao,
    private val liveLocationUseCase: ManageLiveLocationSessionUseCase,
    private val outboundGateway: RelaisOutboundGateway,
    private val engineCoordinator: RelaisNodeEngineCoordinator,
) : ProfileNetworkQueryPort {

    override fun observeSettings(): Flow<AppSettingsSnapshot> =
        db.observeAreas("identity", "settings")
            .map { readSettingsSnapshot() }
            .flowOn(Dispatchers.IO)

    override fun observeContactsByTrust(trustLevel: ContactTrustLevel): Flow<List<ContactModel>> =
        db.observeAreas("contacts")
            .map { contactsDao.listContactsByTrust(trustLevel.toDb()).map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    override fun observeContact(destHash: String): Flow<ContactModel?> =
        db.observeAreas("contacts")
            .map { contactsDao.getContact(destHash)?.toDomain() }
            .flowOn(Dispatchers.IO)

    override fun observeLatestAnnouncedName(destHash: String): Flow<String?> =
        db.observeAreas("announces")
            .map { networkDao.findAnnounce(destHash)?.displayName?.takeIf { it.isNotBlank() } }
            .flowOn(Dispatchers.IO)

    override fun observeContactLocationTrack(destHash: String): Flow<ContactLocationTrack> =
        db.observeAreas("telemetry")
            .map {
                val now = System.currentTimeMillis()
                ContactLocationTrackBuilder.buildTrackWithFallback(
                    last24hSamples = telemetryDao.listSamplesForSenderSince(
                        destHash,
                        now - ContactLocationTrack.LAST_24_HOURS_MS,
                    ),
                    latestFallback = telemetryDao.getLatestSampleForSender(destHash),
                    nowMs = now,
                )
            }
            .flowOn(Dispatchers.IO)

    override fun observeContactTelemetry(destHash: String): Flow<ContactTelemetryOverview> =
        db.observeAreas("telemetry")
            .map {
                val now = System.currentTimeMillis()
                ContactTelemetryParser.buildOverview(
                    last24hSamples = telemetryDao.listSamplesForSenderSince(
                        destHash,
                        now - ContactLocationTrack.LAST_24_HOURS_MS,
                    ),
                    latestFallback = telemetryDao.getLatestSampleForSender(destHash),
                    nowMs = now,
                )
            }
            .flowOn(Dispatchers.IO)

    override fun observeActiveLiveLocationSessions(): Flow<List<LiveLocationSession>> =
        db.observeAreas("location_sessions")
            .map { liveLocationUseCase.activeResumableSessions(System.currentTimeMillis()) }
            .flowOn(Dispatchers.IO)

    override fun observeCallHistory(limit: Int): Flow<List<CallHistoryModel>> =
        db.observeAreas("calls")
            .map { networkDao.listCallHistory(limit).map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    override fun observeUnreadMissedCalls(): Flow<Int> =
        db.observeAreas("calls")
            .map { networkDao.unreadMissedCallCount() }
            .flowOn(Dispatchers.IO)

    override fun observeInterfaces(): Flow<List<InterfaceConfigModel>> =
        db.observeAreas("interfaces")
            .map { networkDao.listInterfaces().map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    override fun observeInterfaceStatuses(): Flow<List<InterfaceStatusModel>> =
        RelaisRuntimeState.snapshot.map { snap -> snap.interfaceStatuses.map { it.toDomain() } }

    override fun observeAnnounces(limit: Int): Flow<List<AnnounceModel>> =
        db.observeAreas("announces")
            .map { networkDao.listAnnounces(limit).map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    override suspend fun updateDisplayName(newName: String) = withContext(Dispatchers.IO) {
        identityDao.updateProfile(displayName = newName)
        engineCoordinator.publishSnapshot()
        engineCoordinator.announceAllDestinations()
    }

    override suspend fun setThemeMode(modeCode: String) = withContext(Dispatchers.IO) {
        identityDao.setThemeMode(ThemeMode.fromCode(modeCode))
    }

    override suspend fun setDynamicColorsEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        identityDao.setDynamicColorsEnabled(enabled)
    }

    override suspend fun setLiveLocationInterval(interval: LiveLocationInterval) = withContext(Dispatchers.IO) {
        identityDao.setLiveLocationInterval(interval)
        RelaisNodeService.sendAction(appContext, RelaisNodeService.ACTION_REFRESH_LIVE_LOCATION)
    }

    override suspend fun setMediaQualityMode(
        mode: fr.sakemaer.relais.features.media.domain.MediaQualityMode,
        disableLoraIfNeeded: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val ifaces = networkDao.listInterfaces()
        val hasEnabledLora = ifaces.any {
            it.enabled && fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.isLoraInterfaceType(it.type, it.id)
        }
        var loraDisabled = false
        if (fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.requiresDisablingLoraForMode(mode, hasEnabledLora)) {
            if (!disableLoraIfNeeded) return@withContext false
            ifaces.filter {
                it.enabled && fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.isLoraInterfaceType(it.type, it.id)
            }.forEach { iface ->
                networkDao.upsertInterface(iface.copy(enabled = false))
                loraDisabled = true
            }
        }
        identityDao.setMediaQualityMode(mode)
        if (loraDisabled) {
            RelaisNodeService.sendAction(appContext, RelaisNodeService.ACTION_RELOAD_INTERFACES)
        }
        true
    }

    override suspend fun setAllowUnknownMessages(allowed: Boolean) = withContext(Dispatchers.IO) {
        identityDao.setAllowUnknownMessages(allowed)
    }

    override suspend fun setAllowUnknownCalls(allowed: Boolean) = withContext(Dispatchers.IO) {
        identityDao.setAllowUnknownCalls(allowed)
    }

    override suspend fun setTypingIndicatorsEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        identityDao.setTypingIndicatorsEnabled(enabled)
        if (!enabled) RelaisTypingStateStore.clearAll()
    }

    override suspend fun setEcoEnergyMode(eco: Boolean) = withContext(Dispatchers.IO) {
        identityDao.setEcoEnergyMode(eco)
    }

    override suspend fun unblockContact(destHash: String) = withContext(Dispatchers.IO) {
        contactsDao.updateTrustState(destHash, ContactTrustState.TRUSTED)
    }

    override suspend fun upsertInterface(config: InterfaceConfigModel) = withContext(Dispatchers.IO) {
        val isLora = fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.isLoraInterfaceType(config.type, config.id)
        if (config.enabled && isLora &&
            !fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.canEnableLoraInterface(identityDao.getMediaQualityMode())
        ) {
            return@withContext
        }
        networkDao.upsertInterface(config.toDb())
        RelaisNodeService.sendAction(appContext, RelaisNodeService.ACTION_RELOAD_INTERFACES)
    }

    override suspend fun deleteInterface(id: String) = withContext(Dispatchers.IO) {
        networkDao.deleteInterface(id)
        RelaisNodeService.sendAction(appContext, RelaisNodeService.ACTION_RELOAD_INTERFACES)
    }

    override suspend fun setPropagationConfig(mode: String, nodeHex: String) = withContext(Dispatchers.IO) {
        identityDao.putSetting(IdentityAndSettingsDao.KEY_PROPAGATION_MODE, mode)
        if (nodeHex.length == 32) {
            identityDao.putSetting(IdentityAndSettingsDao.KEY_PROPAGATION_NODE, nodeHex)
        }
        engineCoordinator.onPropagationConfigChanged()
    }

    override suspend fun selectManualPropagationNode(nodeHex: String) = withContext(Dispatchers.IO) {
        identityDao.putSetting(IdentityAndSettingsDao.KEY_PROPAGATION_MODE, "manual")
        identityDao.putSetting(IdentityAndSettingsDao.KEY_PROPAGATION_NODE, nodeHex)
        engineCoordinator.onPropagationConfigChanged()
    }

    override suspend fun syncPropagationNow() {
        RelaisNodeService.sendAction(appContext, RelaisNodeService.ACTION_SYNC_NOW)
    }

    override suspend fun announceNow() = withContext(Dispatchers.IO) {
        engineCoordinator.announceAllDestinations()
    }

    override suspend fun setCallMode(modeId: Int) = withContext(Dispatchers.IO) {
        identityDao.putSetting(IdentityAndSettingsDao.KEY_CALL_MODE, modeId.toString())
        LxstCallMode.fromId(modeId)?.let { RelaisRuntimeState.activeCallEngine?.defaultMode = it }
        Unit
    }

    override suspend fun setCallProfile(profileId: Int) = withContext(Dispatchers.IO) {
        identityDao.putSetting(IdentityAndSettingsDao.KEY_CALL_PROFILE, profileId.toString())
        LxstCallProfile.fromId(profileId)?.let { RelaisRuntimeState.activeCallEngine?.defaultProfile = it }
        Unit
    }

    override suspend fun fetchNomadPage(
        rawAddress: String,
        currentNodeHex: String,
        formValues: Map<String, String>,
    ): NomadPageResult = withContext(Dispatchers.IO) {
        val parsed = NomadNetClient.parseAddress(rawAddress, currentNodeHex)
            ?: return@withContext NomadPageResult(false, "", currentNodeHex, "", "Invalid address")
        val fullKey = "${parsed.nodeHashHex}:${parsed.path}"
        val t = engineCoordinator.transport
            ?: return@withContext NomadPageResult(false, fullKey, parsed.nodeHashHex, "", null)
        val res = NomadNetClient(t).fetchPage(parsed.nodeHashHex, parsed.path, formValues)
        NomadPageResult(
            ok = res.ok,
            fullKey = fullKey,
            nodeHashHex = parsed.nodeHashHex,
            markup = res.markup,
            error = res.error,
        )
    }

    override suspend fun markMissedCallsRead() = withContext(Dispatchers.IO) {
        networkDao.markMissedCallsRead()
    }

    override suspend fun enableBleInterface() = withContext(Dispatchers.IO) {
        val ble = networkDao.listInterfaces().firstOrNull { it.type == "BLE_MESH" } ?: return@withContext
        networkDao.upsertInterface(ble.copy(enabled = true))
        RelaisNodeService.sendAction(appContext, RelaisNodeService.ACTION_RELOAD_INTERFACES)
    }

    private fun readSettingsSnapshot(): AppSettingsSnapshot {
        val local = identityDao.getLocalIdentityRow()
        val settings = identityDao.getAllSettings()
        val allowUnknownMessages = settings[IdentityAndSettingsDao.KEY_ALLOW_UNKNOWN_MESSAGES] == "1"
        val allowUnknownCalls = settings[IdentityAndSettingsDao.KEY_ALLOW_UNKNOWN_CALLS] == "1"
        val typingEnabled = settings[IdentityAndSettingsDao.KEY_TYPING_INDICATORS] != "0"
        val liveInterval = LiveLocationInterval.fromSeconds(
            settings[IdentityAndSettingsDao.KEY_LIVE_LOCATION_INTERVAL_SEC]?.toIntOrNull(),
        )
        val mediaQuality = fr.sakemaer.relais.features.media.domain.MediaQualityMode.fromCode(
            settings[fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.SETTING_KEY],
        )
        return AppSettingsSnapshot(
            displayName = local?.displayName ?: "Relais",
            lxmfDestHash = local?.lxmfDestHash.orEmpty(),
            identityHash = local?.identityHash.orEmpty(),
            publicKeyHex = local?.publicKeyHex.orEmpty(),
            onboardingDone = local?.onboardingDone == true,
            themeModeCode = ThemeMode.fromCode(settings[IdentityAndSettingsDao.KEY_THEME_MODE] ?: ThemeMode.SYSTEM.code).code,
            dynamicColors = (settings[IdentityAndSettingsDao.KEY_DYNAMIC_COLORS] ?: "1") == "1",
            liveLocationInterval = liveInterval,
            mediaQualityMode = mediaQuality,
            privacySettings = fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings(
                allowUnknownMessages = allowUnknownMessages,
                allowUnknownCalls = allowUnknownCalls,
                typingIndicatorsEnabled = typingEnabled,
            ),
            ecoEnergyMode = settings[IdentityAndSettingsDao.KEY_ENERGY_MODE] == "eco",
            propagationMode = settings[IdentityAndSettingsDao.KEY_PROPAGATION_MODE] ?: "auto",
            propagationNode = settings[IdentityAndSettingsDao.KEY_PROPAGATION_NODE].orEmpty(),
            callModeId = settings[IdentityAndSettingsDao.KEY_CALL_MODE]?.toIntOrNull()
                ?: LxstCallMode.DEFAULT.id,
            callProfileId = settings[IdentityAndSettingsDao.KEY_CALL_PROFILE]?.toIntOrNull()
                ?: LxstCallProfile.DEFAULT.id,
        )
    }
}
