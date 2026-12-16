package fr.sakemaer.relais.features.location

import fr.sakemaer.relais.features.advanced.domain.model.AnnounceModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceStatusModel
import fr.sakemaer.relais.features.calls.domain.model.CallHistoryModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.contacts.presentation.buildContactProfileUiStateFlow
import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrackBuilder
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryDisplayState
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryExtras
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryParser
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryReading
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageRequestPreview
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.settings.domain.model.AppSettingsSnapshot
import fr.sakemaer.relais.features.settings.domain.repository.NomadPageResult
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import fr.sakemaer.relais.ui.navigation.RefCountedSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class TelemetryLoadingAndExpiryFixTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !(File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile)) {
            dir = dir.parentFile
        }
        return dir ?: error("Unable to locate repo root")
    }

    @Test
    fun profileStateMarksTelemetryUnloadedUntilDbResolvesAndPreservesDataAcrossRefresh() = runBlocking {
        val dest = "abcdef0123456789abcdef0123456789"
        val initialGate = CompletableDeferred<ContactTelemetryOverview>()
        val secondGate = CompletableDeferred<ContactTelemetryOverview>()
        val observeCalls = AtomicInteger(0)
        val refreshTrigger = MutableStateFlow(0L)
        val sel = RefCountedSelection<String>()
        val scope = CoroutineScope(coroutineContext + Job())
        try {
            val stateFlow = buildContactProfileUiStateFlow(
                targetDestHash = sel.current,
                messagingRepo = FakeMessagingPort(),
                profileRepo = FakeProfilePort(
                    contact = ContactModel(
                        destHash = dest,
                        displayName = "Bob",
                        avatarPath = "",
                        identityHash = "id",
                        publicKeyHex = "pk",
                        trustLevel = ContactTrustLevel.TRUSTED,
                        verifiedAtMs = 1L,
                        createdAtMs = 1L,
                        updatedAtMs = 1L,
                        supportsReadReceipts = true,
                        announcedName = "Bob",
                        customName = "",
                    ),
                    observeTelemetry = {
                        flow {
                            val idx = observeCalls.incrementAndGet()
                            val value = if (idx == 1) initialGate.await() else secondGate.await()
                            emit(value)
                        }
                    },
                ),
                telemetryRefreshTrigger = refreshTrigger,
            ).stateIn(scope)

            sel.acquire(dest)
            val loadingState = withTimeout(2_000L) {
                stateFlow.first { it.targetDestHash == dest && it.contactLoaded }
            }
            assertFalse("Telemetry must report telemetryLoaded=false while DB query is pending", loadingState.telemetryLoaded)
            assertEquals(
                ContactTelemetryDisplayState.LOADING,
                loadingState.contactTelemetry.resolveDisplayState(loadingState.telemetryLoaded),
            )

            // Resolve initial query with local < 24h point
            val pt1 = ContactLocationPoint(latitude = 43.6047, longitude = 1.4442, timestampMs = 1_733_500_000_000L)
            initialGate.complete(ContactTelemetryOverview(track = ContactLocationTrack(listOf(pt1))))
            val loadedState = withTimeout(2_000L) {
                stateFlow.first { it.telemetryLoaded }
            }
            assertTrue(loadedState.telemetryLoaded)
            assertEquals(1, loadedState.contactTelemetry.track.pointsChronological.size)
            assertEquals(
                ContactTelemetryDisplayState.MAP,
                loadedState.contactTelemetry.resolveDisplayState(loadedState.telemetryLoaded),
            )

            // Refresh trigger re-queries DB WITHOUT resetting telemetryLoaded back to false or flashing empty
            refreshTrigger.value = 1L
            withTimeout(2_000L) {
                while (observeCalls.get() < 2) {
                    kotlinx.coroutines.delay(5L)
                }
            }
            assertTrue("Refresh trigger must keep telemetryLoaded=true while awaiting updated query", stateFlow.value.telemetryLoaded)
            assertEquals(1, stateFlow.value.contactTelemetry.track.pointsChronological.size)

            // When refresh emits an empty overview (e.g. expired), telemetryLoaded stays true and resolves to EMPTY
            secondGate.complete(ContactTelemetryOverview())
            val emptyAfterRefresh = withTimeout(2_000L) {
                stateFlow.first { it.telemetryLoaded && !it.contactTelemetry.hasAnyTelemetry }
            }
            assertEquals(
                ContactTelemetryDisplayState.EMPTY,
                emptyAfterRefresh.contactTelemetry.resolveDisplayState(emptyAfterRefresh.telemetryLoaded),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun displayStateAndSensorGatingPreventFalseEmptyAndBlankSensorScreens() {
        val nowMs = 1_733_500_000_000L
        val emptyOverview = ContactTelemetryOverview()

        assertEquals(ContactTelemetryDisplayState.LOADING, emptyOverview.resolveDisplayState(isTelemetryLoaded = false))
        assertEquals(ContactTelemetryDisplayState.EMPTY, emptyOverview.resolveDisplayState(isTelemetryLoaded = true))
        assertFalse(emptyOverview.hasDisplayableReading)

        // GPS point present -> MAP even before reload finishes
        val mapOverview = ContactTelemetryOverview(
            track = ContactLocationTrack(listOf(ContactLocationPoint(43.60, 1.44, timestampMs = nowMs - 60_000L))),
        )
        assertEquals(ContactTelemetryDisplayState.MAP, mapOverview.resolveDisplayState(isTelemetryLoaded = false))
        assertEquals(ContactTelemetryDisplayState.MAP, mapOverview.resolveDisplayState(isTelemetryLoaded = true))

        // Standalone non-GPS sensor (battery / cpu) -> SENSORS
        val sensorOverview = ContactTelemetryOverview(
            latestReading = ContactTelemetryReading(
                timestampMs = nowMs - 60_000L,
                isLive = false,
                extras = ContactTelemetryExtras(batteryPercent = 88),
            ),
        )
        assertTrue(sensorOverview.hasDisplayableReading)
        assertTrue(sensorOverview.hasAnyTelemetry)
        assertEquals(ContactTelemetryDisplayState.SENSORS, sensorOverview.resolveDisplayState(isTelemetryLoaded = false))
        assertEquals(ContactTelemetryDisplayState.SENSORS, sensorOverview.resolveDisplayState(isTelemetryLoaded = true))

        // Speed/bearing only without GPS location or other sensors has nothing renderable without selectedPoint -> EMPTY, never blank SENSORS
        val speedOnlyOverview = ContactTelemetryOverview(
            latestReading = ContactTelemetryReading(
                timestampMs = nowMs - 60_000L,
                isLive = true,
                extras = ContactTelemetryExtras(speedMps = 4.2, bearingDeg = 90.0),
            ),
        )
        assertFalse(speedOnlyOverview.hasDisplayableReading)
        assertFalse(speedOnlyOverview.hasAnyTelemetry)
        assertEquals(ContactTelemetryDisplayState.LOADING, speedOnlyOverview.resolveDisplayState(isTelemetryLoaded = false))
        assertEquals(ContactTelemetryDisplayState.EMPTY, speedOnlyOverview.resolveDisplayState(isTelemetryLoaded = true))
    }

    @Test
    fun expiry24hIsEnforcedAcrossFallbackBuilderParserAndWindowFilter() {
        val nowMs = 1_733_500_000_000L
        val expiredTsMs = nowMs - ContactLocationTrack.LAST_24_HOURS_MS - 60_000L
        val validTsMs = nowMs - ContactLocationTrack.LAST_24_HOURS_MS + 60_000L

        val expiredGeoSample = """{"lat":43.60,"lon":1.44,"batt":50,"ts":${expiredTsMs / 1000L},"live":true}""" to expiredTsMs
        val validGeoSample = """{"lat":43.61,"lon":1.45,"batt":65,"ts":${validTsMs / 1000L},"live":false}""" to validTsMs
        val expiredSensorSample = """{"batt":50,"cpu":22.0,"ts":${expiredTsMs / 1000L},"live":true}""" to expiredTsMs
        val validSensorSample = """{"batt":65,"cpu":18.0,"ts":${validTsMs / 1000L},"live":false}""" to validTsMs

        // Expired (>24h) fallback must NOT leak onto map or sensors
        val expiredTrack = ContactLocationTrackBuilder.buildTrackWithFallback(
            last24hSamples = emptyList(),
            latestFallback = expiredGeoSample,
            nowMs = nowMs,
        )
        assertTrue("Expired (>24h) fallback track must be empty", expiredTrack.isEmpty)

        val expiredOverview = ContactTelemetryParser.buildOverview(
            last24hSamples = emptyList(),
            latestFallback = expiredSensorSample,
            nowMs = nowMs,
        )
        assertFalse("Expired (>24h) overview must report no telemetry", expiredOverview.hasAnyTelemetry)
        assertNull(expiredOverview.latestReading)
        assertEquals(ContactTelemetryDisplayState.EMPTY, expiredOverview.resolveDisplayState(isTelemetryLoaded = true))

        // Valid (<24h) fallback when last24h list empty still resolves
        val validTrack = ContactLocationTrackBuilder.buildTrackWithFallback(
            last24hSamples = emptyList(),
            latestFallback = validGeoSample,
            nowMs = nowMs,
        )
        assertEquals(1, validTrack.pointsChronological.size)

        val validFallbackOverview = ContactTelemetryParser.buildOverview(
            last24hSamples = emptyList(),
            latestFallback = validSensorSample,
            nowMs = nowMs,
        )
        assertTrue(validFallbackOverview.hasAnyTelemetry)
        assertEquals(65, validFallbackOverview.effectiveBatteryPercent)

        // In-memory overview window filter expires stale samples past 24h while keeping <= 24h ones
        val mixedOverview = ContactTelemetryOverview(
            track = ContactLocationTrack(
                listOf(
                    ContactLocationPoint(43.60, 1.44, timestampMs = expiredTsMs),
                    ContactLocationPoint(43.61, 1.45, timestampMs = validTsMs),
                ),
            ),
            latestReading = ContactTelemetryReading(
                timestampMs = validTsMs,
                isLive = false,
                extras = ContactTelemetryExtras(batteryPercent = 65),
            ),
        )
        val filtered = mixedOverview.activeWithinWindowAt(nowMs)
        assertEquals(1, filtered.track.pointsChronological.size)
        assertEquals(43.61, filtered.track.latest!!.latitude, 0.0001)
        assertEquals(65, filtered.latestReading?.extras?.batteryPercent)
        // Re-filtering already-valid overview returns the exact same instance
        assertTrue(filtered.activeWithinWindowAt(nowMs) === filtered)

        val laterNowMs = validTsMs + ContactLocationTrack.LAST_24_HOURS_MS + 1_000L
        val allExpired = mixedOverview.activeWithinWindowAt(laterNowMs)
        assertTrue(allExpired.track.isEmpty)
        assertNull(allExpired.latestReading)
        assertEquals(ContactTelemetryDisplayState.EMPTY, allExpired.resolveDisplayState(isTelemetryLoaded = true))
    }

    @Test
    fun wiringAndStrongBoxVaultConcurrencyGuardsAreInPlace() {
        val root = findRepoRoot()
        val appSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais")
        val runtimeSrc = File(root, "android-reticulum-runtime/src/main/kotlin/fr/sakemaer/relais")

        val vmSrc = File(appSrc, "features/contacts/presentation/ContactProfileViewModel.kt").readText()
        assertTrue(vmSrc.contains("val telemetryLoaded: Boolean = false"))
        assertTrue(vmSrc.contains("fun refreshTelemetry()"))

        val overlaySrc = File(appSrc, "ui/ContactProfileLocationOverlay.kt").readText()
        assertTrue(overlaySrc.contains("lastLoadedTelemetry"))
        assertTrue(overlaySrc.contains("activeWithinWindowAt("))
        assertTrue(overlaySrc.contains("isLoading = !isTelemetryLoaded"))
        assertTrue(overlaySrc.contains("if (isStateCurrent && uiState.telemetryLoaded)"))

        val dialogSrc = File(appSrc, "features/location/presentation/ContactLocationMapDialog.kt").readText()
        assertTrue(dialogSrc.contains("isLoading: Boolean = false"))
        assertTrue(dialogSrc.contains("resolveDisplayState(isTelemetryLoaded = !isLoading)"))
        assertTrue(dialogSrc.contains("ContactTelemetryDisplayState.LOADING"))
        assertTrue(dialogSrc.contains("ContactTelemetryLoadingView("))

        val sensorsSrc = File(appSrc, "features/location/presentation/ContactTelemetrySensorsView.kt").readText()
        assertTrue(sensorsSrc.contains("fun ContactTelemetryLoadingView("))

        val vaultSrc = File(runtimeSrc, "reticulum/security/AndroidKeystoreVault.kt").readText()
        assertTrue(vaultSrc.contains("private val cipherLock = Any()"))
        assertTrue(vaultSrc.contains("synchronized(cipherLock)"))
    }

    private class FakeMessagingPort : MessagingQueryPort {
        override fun observeSharedMediaCount(conversationId: String): Flow<Int> = flowOf(0)
        override fun observeConversationPreviews(): Flow<Map<String, ConversationPreview>> = flowOf(emptyMap())
        override fun observeConversationSettings(): Flow<Map<String, ConversationSettings>> = flowOf(emptyMap())
        override fun observeGroups(): Flow<List<GroupModel>> = flowOf(emptyList())
        override fun observeGroup(groupId: String): Flow<GroupModel?> = flowOf(null)
        override fun observeGroupMembers(groupId: String, activeOnly: Boolean): Flow<List<GroupMemberModel>> = flowOf(emptyList())
        override fun observeMessages(conversationId: String, limit: Int): Flow<List<MessageModel>> = flowOf(emptyList())
        override fun observeReactions(conversationId: String): Flow<Map<String, List<MessageReactionModel>>> = flowOf(emptyMap())
        override fun observeUploadProgress(): Flow<Map<String, Float?>> = flowOf(emptyMap())
        override fun observePeerRoute(destHash: String): Flow<PeerRouteInfo?> = flowOf(null)
        override fun requestPeerRouteIfMissing(destHash: String) {}
        override fun observeTypingIndicators(): Flow<Map<String, List<PeerTypingState>>> = flowOf(emptyMap())
        override fun notifyTypingActivity(conversationId: String, isGroup: Boolean, activity: TypingKind?) {}
        override fun observeSharedMedia(conversationId: String, limit: Int): Flow<List<MessageModel>> = flowOf(emptyList())
        override fun observePendingRequestPreviews(): Flow<List<MessageRequestPreview>> = flowOf(emptyList())
        override suspend fun setPinned(conversationId: String, pinned: Boolean) {}
        override suspend fun setMuted(conversationId: String, muted: Boolean) {}
        override suspend fun setArchived(conversationId: String, archived: Boolean) {}
        override suspend fun markConversationReadOnly(conversationId: String) {}
        override suspend fun markConversationRead(conversationId: String, isGroup: Boolean, isSelfNote: Boolean) {}
        override suspend fun clearConversation(conversationId: String) {}
        override suspend fun deleteMessage(messageHash: String) {}
        override suspend fun sendText(conversationId: String, isGroup: Boolean, body: String, replyToHash: String, replyQuote: String) {}
        override suspend fun toggleReaction(conversationId: String, isGroup: Boolean, targetHash: String, emoji: String, currentlyMine: Boolean) {}
    }

    private class FakeProfilePort(
        private val contact: ContactModel?,
        private val observeTelemetry: (String) -> Flow<ContactTelemetryOverview>,
    ) : ProfileNetworkQueryPort {
        override fun observeContact(destHash: String): Flow<ContactModel?> = flowOf(contact)
        override fun observeContactTelemetry(destHash: String): Flow<ContactTelemetryOverview> = observeTelemetry(destHash)
        override fun observeSettings(): Flow<AppSettingsSnapshot> = flowOf(
            AppSettingsSnapshot(
                displayName = "Me",
                lxmfDestHash = "me",
                identityHash = "id",
                publicKeyHex = "pk",
                onboardingDone = true,
                themeModeCode = "system",
                dynamicColors = false,
                liveLocationInterval = LiveLocationInterval.ONE_MIN,
                privacySettings = PrivacySettings(),
                ecoEnergyMode = false,
                propagationMode = "auto",
                propagationNode = "",
                callModeId = 0,
                callProfileId = 0,
            ),
        )
        override fun observeContactsByTrust(trustLevel: ContactTrustLevel): Flow<List<ContactModel>> = flowOf(emptyList())
        override fun observeLatestAnnouncedName(destHash: String): Flow<String?> = flowOf("Bob")
        override fun observeContactLocationTrack(destHash: String): Flow<ContactLocationTrack> = flowOf(ContactLocationTrack(emptyList()))
        override fun observeActiveLiveLocationSessions(): Flow<List<LiveLocationSession>> = flowOf(emptyList())
        override fun observeCallHistory(limit: Int): Flow<List<CallHistoryModel>> = flowOf(emptyList())
        override fun observeUnreadMissedCalls(): Flow<Int> = flowOf(0)
        override fun observeInterfaces(): Flow<List<InterfaceConfigModel>> = flowOf(emptyList())
        override fun observeInterfaceStatuses(): Flow<List<InterfaceStatusModel>> = flowOf(emptyList())
        override fun observeAnnounces(limit: Int): Flow<List<AnnounceModel>> = flowOf(emptyList())
        override suspend fun updateDisplayName(newName: String) {}
        override suspend fun setThemeMode(modeCode: String) {}
        override suspend fun setDynamicColorsEnabled(enabled: Boolean) {}
        override suspend fun setLiveLocationInterval(interval: LiveLocationInterval) {}
        override suspend fun setMediaQualityMode(
            mode: fr.sakemaer.relais.features.media.domain.MediaQualityMode,
            disableLoraIfNeeded: Boolean,
        ): Boolean = true
        override suspend fun setAllowUnknownMessages(allowed: Boolean) {}
        override suspend fun setAllowUnknownCalls(allowed: Boolean) {}
        override suspend fun setTypingIndicatorsEnabled(enabled: Boolean) {}
        override suspend fun setEcoEnergyMode(eco: Boolean) {}
        override suspend fun unblockContact(destHash: String) {}
        override suspend fun upsertInterface(config: InterfaceConfigModel) {}
        override suspend fun deleteInterface(id: String) {}
        override suspend fun setPropagationConfig(mode: String, nodeHex: String) {}
        override suspend fun selectManualPropagationNode(nodeHex: String) {}
        override suspend fun syncPropagationNow() {}
        override suspend fun announceNow() {}
        override suspend fun setCallMode(modeId: Int) {}
        override suspend fun setCallProfile(profileId: Int) {}
        override suspend fun fetchNomadPage(rawAddress: String, currentNodeHex: String, formValues: Map<String, String>): NomadPageResult =
            NomadPageResult(false, "", currentNodeHex, "", null)
        override suspend fun markMissedCallsRead() {}
        override suspend fun enableBleInterface() {}
    }
}
