package fr.sakemaer.relais.features.settings.domain.repository

import fr.sakemaer.relais.features.advanced.domain.model.AnnounceModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceStatusModel
import fr.sakemaer.relais.features.calls.domain.model.CallHistoryModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.settings.domain.model.AppSettingsSnapshot
import kotlinx.coroutines.flow.Flow

interface ProfileNetworkQueryPort {
    fun observeSettings(): Flow<AppSettingsSnapshot>
    fun observeContactsByTrust(trustLevel: ContactTrustLevel): Flow<List<ContactModel>>
    fun observeContact(destHash: String): Flow<ContactModel?>
    fun observeLatestAnnouncedName(destHash: String): Flow<String?>
    fun observeContactLocationTrack(destHash: String): Flow<ContactLocationTrack>
    fun observeContactTelemetry(destHash: String): Flow<ContactTelemetryOverview>
    fun observeActiveLiveLocationSessions(): Flow<List<LiveLocationSession>>
    fun observeCallHistory(limit: Int): Flow<List<CallHistoryModel>>
    fun observeUnreadMissedCalls(): Flow<Int>
    fun observeInterfaces(): Flow<List<InterfaceConfigModel>>
    fun observeInterfaceStatuses(): Flow<List<InterfaceStatusModel>>
    fun observeAnnounces(limit: Int): Flow<List<AnnounceModel>>
    suspend fun updateDisplayName(newName: String)
    suspend fun setThemeMode(modeCode: String)
    suspend fun setDynamicColorsEnabled(enabled: Boolean)
    suspend fun setLiveLocationInterval(interval: LiveLocationInterval)
    suspend fun setMediaQualityMode(mode: MediaQualityMode, disableLoraIfNeeded: Boolean = false): Boolean
    suspend fun setAllowUnknownMessages(allowed: Boolean)
    suspend fun setAllowUnknownCalls(allowed: Boolean)
    suspend fun setTypingIndicatorsEnabled(enabled: Boolean)
    suspend fun setEcoEnergyMode(eco: Boolean)
    suspend fun unblockContact(destHash: String)
    suspend fun upsertInterface(config: InterfaceConfigModel)
    suspend fun deleteInterface(id: String)
    suspend fun setPropagationConfig(mode: String, nodeHex: String)
    suspend fun selectManualPropagationNode(nodeHex: String)
    suspend fun syncPropagationNow()
    suspend fun announceNow()
    suspend fun setCallMode(modeId: Int)
    suspend fun setCallProfile(profileId: Int)
    suspend fun fetchNomadPage(rawAddress: String, currentNodeHex: String, formValues: Map<String, String>): NomadPageResult
    suspend fun markMissedCallsRead()
    suspend fun enableBleInterface()
}

data class NomadPageResult(
    val ok: Boolean,
    val fullKey: String,
    val nodeHashHex: String,
    val markup: String,
    val error: String?,
)
