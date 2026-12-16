package fr.sakemaer.relais.features.location

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrackBuilder
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySample
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiveLocationUiAndTelemetryInteropTest {

    private class FakeStorage : InboundStoragePort {
        val contacts = HashMap<String, Pair<TrustVerdict?, String?>>()
        val pendingCreated = ArrayList<String>()
        val messages = ArrayList<InboundMessageToPersist>()
        val telemetrySamples = ArrayList<InboundTelemetrySample>()
        override fun getPrivacySettings() = PrivacySettings()
        override fun getContactTrust(destHash: String) = contacts[destHash.lowercase()] ?: (null to null)
        override fun createPendingRequestContact(destHash: String, displayName: String) {
            pendingCreated += destHash
        }
        override fun getGroupState(groupIdHex: String, senderDestHash: String) = GroupMembershipVerdict.JOINED to true
        override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) {}
        override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
        override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {}
        override fun storeInboundMessage(msg: InboundMessageToPersist) { messages += msg }
        override fun storeInboundTelemetrySample(sample: InboundTelemetrySample) { telemetrySamples += sample }
        override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
        override fun getGroupDisplayName(groupIdHex: String) = null
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "app/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun processInboundSilentSidebandTelemetryPersistsLiveTrackPointsAndTelemetryStream() {
        val peer = RnsIdentity.generate()
        val me = RnsIdentity.generate()
        val peerDest = RnsDestination.destinationHash(peer, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val peerHex = RelaisCryptoPrimitives.toHexLower(peerDest)
        val meDest = RnsDestination.destinationHash(me, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val storage = FakeStorage()
        storage.contacts[peerHex] = TrustVerdict.TRUSTED to "Gazelle"
        val nowMs = 1_700_001_000_000L
        val uc = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = nowMs })

        // 1. Silent FIELD_TELEMETRY from Sideband (blank content, integer-scaled coords, no FIELD_COMMANDS)
        val telPayload = MinimalMsgPack.pack(
            mapOf(
                LxmfTelemetryCodec.SID_TIME to 1_700_000_900L,
                LxmfTelemetryCodec.SID_LOCATION to listOf(48_856_600, 2_352_200, 3_500, 0, -100, 500, 1_700_000_900L),
            ),
        )
        val notif1 = uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_900.0,
                title = "",
                content = "",
                fields = mapOf(LxmfConstants.FIELD_TELEMETRY to telPayload),
            ),
        )
        assertNull("Silent FIELD_TELEMETRY must not trigger chat notification", notif1)
        assertEquals("Silent FIELD_TELEMETRY must not add chat bubble", 0, storage.messages.size)
        assertEquals(1, storage.telemetrySamples.size)
        val silentLoc = storage.telemetrySamples[0]
        assertTrue(
            "Silent FIELD_TELEMETRY with blank content must be marked live=true: ${silentLoc.metadataJson}",
            silentLoc.metadataJson.contains("\"live\":true"),
        )

        // 2. FIELD_TELEMETRY_STREAM with 2 distinct fixes -> both fixes persisted to telemetrySamples cleanly
        val fix1 = LxmfTelemetryCodec.encodeTelemetryField(
            LxmfTelemetryCodec.LocationTelemetry(48.8570, 2.3530, 36.0, 0.0, -1.0, 4.0, 1_700_000_930L),
        )
        val fix2 = LxmfTelemetryCodec.encodeTelemetryField(
            LxmfTelemetryCodec.LocationTelemetry(48.8580, 2.3540, 37.0, 0.0, -1.0, 6.0, 1_700_000_960L),
        )
        val notif2 = uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_960.0,
                title = "",
                content = "",
                fields = mapOf(
                    LxmfConstants.FIELD_TELEMETRY_STREAM to listOf(
                        listOf(peerDest, 1_700_000_930L, fix1),
                        listOf(peerDest, 1_700_000_960L, fix2),
                    ),
                ),
            ),
        )
        assertNull(notif2)
        assertEquals(0, storage.messages.size)
        assertEquals(3, storage.telemetrySamples.size)

        // 3. Scientific notation telemetry metadata parses into ContactLocationTrack
        val track = ContactLocationTrackBuilder.buildLast24hTrack(
            listOf("""{"lat":48.8566,"lon":2.3522,"alt":1.5e2,"acc":4.0e-1,"live":true}""" to (nowMs - 10_000L)),
            nowMs = nowMs,
        )
        assertEquals(1, track.pointsChronological.size)
        assertEquals(150.0, track.pointsChronological[0].altitudeM, 0.01)
        assertEquals(0.4, track.pointsChronological[0].accuracyM, 0.01)
        assertTrue(track.pointsChronological[0].isLive)
    }

    @Test
    fun outboundTelemetryIsSilentAndUiWiresLiveSharingIndicatorsAndInlinePicker() {
        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")

        val dispatcherSrc = File(mainSrc, "service/RelaisOutboundDispatcher.kt").readText()
        val gatewaySrc = File(mainSrc, "service/RelaisOutboundGateway.kt").readText()
        val coordinatorSrc = File(mainSrc, "features/location/data/LiveLocationCoordinator.kt").readText()
        val engineSrc = File(mainSrc, "service/RelaisNodeEngineCoordinator.kt").readText()
        val chatsSrc = File(mainSrc, "features/messaging/presentation/ChatsListScreen.kt").readText()
        val actionsSrc = File(mainSrc, "features/messaging/presentation/ConversationActionsSheet.kt").readText()
        val profileSrc = File(mainSrc, "features/contacts/presentation/ContactProfileScreen.kt").readText()
        val mapDialogSrc = File(mainSrc, "features/location/presentation/ContactLocationMapDialog.kt").readText()
        val overlaySrc = File(mainSrc, "ui/RelaisOverlayHost.kt").readText()
        val rootSrc = File(mainSrc, "ui/RelaisRootApp.kt").readText()
        val inlineOverlayFile = File(mainSrc, "ui/ContactProfileLocationOverlay.kt")

        assertFalse(
            "RelaisOutboundDispatcher must NOT send literal 'LIVE' body text in telemetry messages",
            dispatcherSrc.contains("content = \"LIVE\""),
        )
        assertFalse(
            "RelaisOutboundDispatcher must NOT expose active sendTelemetryRequest",
            dispatcherSrc.contains("sendTelemetryRequest("),
        )
        assertFalse(
            "RelaisOutboundGateway must NOT expose active requestPeerTelemetry",
            gatewaySrc.contains("requestPeerTelemetry("),
        )
        assertTrue(
            "LiveLocationCoordinator must expose sendImmediateFixIfSharing",
            coordinatorSrc.contains("fun sendImmediateFixIfSharing("),
        )
        assertTrue(
            "RelaisNodeEngineCoordinator must respond to incoming CMD_TELEMETER_REQUEST only via active live session",
            engineSrc.contains("isTelemeterRequest") && engineSrc.contains("sendImmediateFixIfSharing"),
        )
        val sharedUiComponents = File(
            findRepoRoot(),
            "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/components",
        )
        val sharedListSrc = File(sharedUiComponents, "SharedListComponents.kt").readText()
        assertTrue(
            "ChatsListScreen must expose isSharingLiveLocation via SharedConversationRowContent with Icons.Default.MyLocation",
            chatsSrc.contains("isSharingLiveLocation") &&
                chatsSrc.contains("SharedConversationRowContent(") &&
                sharedListSrc.contains("Icons.Default.MyLocation") &&
                sharedListSrc.contains("Color(0xFF22A06B)"),
        )
        assertTrue(
            "ConversationActionsSheet must populate isSharingLiveLocation from activeLiveConversationIds",
            actionsSrc.contains("activeLiveConversationIds"),
        )
        assertTrue(
            "ContactProfileScreen must show active outbound live session status and allow stopping it",
            profileSrc.contains("activeOutboundLiveSession") && profileSrc.contains("onStopLiveLocation"),
        )
        assertFalse(
            "ContactLocationMapDialog must remain receive-only with no onRefreshLocation trigger",
            mapDialogSrc.contains("onRefreshLocation"),
        )
        assertTrue(
            "ContactProfileLocationOverlay.kt must exist, render LocationPickerSheet inline, and avoid auto telemetry requests",
            inlineOverlayFile.isFile &&
                inlineOverlayFile.readText().contains("LocationPickerSheet") &&
                !inlineOverlayFile.readText().contains("requestPeerTelemetry"),
        )
        assertTrue(
            "RelaisOverlayHost must delegate PROFILE route to ContactProfileLocationOverlay",
            overlaySrc.contains("ContactProfileLocationOverlay"),
        )
        assertFalse(
            "RelaisRootApp must NOT bounce ContactProfileScreen back to conversation via onShareLocationForContact",
            rootSrc.contains("onShareLocationForContact"),
        )
        assertFalse(
            "RelaisOutboundDispatcher must NOT build collector telemetry requests",
            dispatcherSrc.contains("isCollectorRequest = true"),
        )
        val desktopSrc = File(findRepoRoot(), "desktop/src/main/kotlin/fr/sakemaer/relais/desktop")
        val desktopControllerSrc = File(desktopSrc, "engine/DesktopAppController.kt").readText()
        val desktopAppSrc = File(desktopSrc, "ui/DesktopApp.kt").readText()
        val sensorsViewSrc = File(mainSrc, "features/location/presentation/ContactTelemetrySensorsView.kt").readText()
        val sharedSensorsViewSrc = File(sharedUiComponents, "SharedTelemetrySensorsView.kt").readText()
        val sharedTelemetryLightboxSrc = File(
            findRepoRoot(),
            "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/SharedTelemetryAndLightbox.kt",
        ).readText()
        assertTrue(
            "ContactProfileScreen must expose passive onViewTelemetry button and both Android/Desktop telemetry views must remain receive-only",
            profileSrc.contains("onViewTelemetry") &&
                sensorsViewSrc.contains("SharedTelemetryEmptyView(") &&
                !sensorsViewSrc.contains("onRequestTelemetry") &&
                !sharedSensorsViewSrc.contains("onRequestTelemetry") &&
                !sharedSensorsViewSrc.contains("telemetry_request_action") &&
                !sharedTelemetryLightboxSrc.contains("onRefreshTelemetry") &&
                !desktopControllerSrc.contains("fun requestTelemetry") &&
                !desktopAppSrc.contains("onRefreshTelemetry"),
        )
    }

    @Test
    fun buildTrackWithFallbackUsesLatestRecentFixWithin24hAndDropsExpiredFallback() {
        val nowMs = 1_700_500_000_000L
        val olderMs = nowMs - 48L * 3600_000L
        val olderSample = """{"lat":48.8566,"lon":2.3522,"alt":35.0,"acc":8.0,"ts":${olderMs / 1000L},"live":true}""" to olderMs

        val expiredFallbackTrack = ContactLocationTrackBuilder.buildTrackWithFallback(
            last24hSamples = emptyList(),
            latestFallback = olderSample,
            nowMs = nowMs,
        )
        assertTrue(expiredFallbackTrack.isEmpty)

        val within12hMs = nowMs - 12L * 3600_000L
        val validFallbackSample = """{"lat":48.8566,"lon":2.3522,"alt":35.0,"acc":8.0,"ts":${within12hMs / 1000L},"live":true}""" to within12hMs
        val validFallbackTrack = ContactLocationTrackBuilder.buildTrackWithFallback(
            last24hSamples = emptyList(),
            latestFallback = validFallbackSample,
            nowMs = nowMs,
        )
        assertEquals(1, validFallbackTrack.pointsChronological.size)
        assertFalse(validFallbackTrack.isActivelyLiveAt(nowMs))
        assertEquals(48.8566, validFallbackTrack.latest!!.latitude, 0.0001)

        val recentMs = nowMs - 120_000L
        val recentSample = """{"lat":45.7640,"lon":4.8357,"alt":170.0,"acc":5.0,"ts":${recentMs / 1000L},"live":true}""" to recentMs
        val recentTrack = ContactLocationTrackBuilder.buildTrackWithFallback(
            last24hSamples = listOf(recentSample),
            latestFallback = olderSample,
            nowMs = nowMs,
        )
        assertEquals(1, recentTrack.pointsChronological.size)
        assertEquals(45.7640, recentTrack.latest!!.latitude, 0.0001)
    }

    @Test
    fun processInboundFiltersCollectorStreamBySenderAndPreservesMediaWithTelemetry() {
        val peer = RnsIdentity.generate()
        val other = RnsIdentity.generate()
        val me = RnsIdentity.generate()
        val peerDest = RnsDestination.destinationHash(peer, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val otherDest = RnsDestination.destinationHash(other, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val peerHex = RelaisCryptoPrimitives.toHexLower(peerDest)
        val meDest = RnsDestination.destinationHash(me, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val storage = FakeStorage()
        storage.contacts[peerHex] = TrustVerdict.TRUSTED to "Gazelle"
        val nowMs = 1_700_001_000_000L
        val uc = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = nowMs })

        // 1. FIELD_TELEMETRY_STREAM containing another peer's fix + sender's fix -> ignore other peer
        val ownFix = LxmfTelemetryCodec.encodeTelemetryField(
            LxmfTelemetryCodec.LocationTelemetry(48.8566, 2.3522, 35.0, 0.0, -1.0, 5.0, 1_700_000_800L),
        )
        val otherFix = LxmfTelemetryCodec.encodeTelemetryField(
            LxmfTelemetryCodec.LocationTelemetry(40.7128, -74.0060, 10.0, 0.0, -1.0, 5.0, 1_700_000_850L),
        )
        uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_860.0,
                title = "",
                content = "",
                fields = mapOf(
                    LxmfConstants.FIELD_TELEMETRY_STREAM to listOf(
                        listOf(otherDest, 1_700_000_850L, otherFix),
                        listOf(peerDest, 1_700_000_800L, ownFix),
                    ),
                ),
            ),
        )
        assertEquals(0, storage.messages.size)
        assertEquals(1, storage.telemetrySamples.size)
        assertTrue(storage.telemetrySamples[0].metadataJson.contains("48.8566"))
        assertFalse(storage.telemetrySamples[0].metadataJson.contains("40.7128"))

        // 2. Message carrying BOTH FIELD_IMAGE AND FIELD_TELEMETRY -> persists IMAGE bubble AND telemetry sample (no LOCATION bubble)
        storage.messages.clear()
        storage.telemetrySamples.clear()
        uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_900.0,
                title = "",
                content = "",
                fields = mapOf(
                    LxmfConstants.FIELD_IMAGE to listOf("jpg".encodeToByteArray(), byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())),
                    LxmfConstants.FIELD_TELEMETRY to ownFix,
                ),
            ),
        )
        assertEquals(1, storage.messages.size)
        assertEquals("IMAGE", storage.messages[0].kind)
        assertEquals(1, storage.telemetrySamples.size)
    }

    @Test
    fun sidebandTextWithTelemetryStaysTextWhileRelaisLocationPinShowsLocationBubble() {
        val peer = RnsIdentity.generate()
        val stranger = RnsIdentity.generate()
        val me = RnsIdentity.generate()
        val peerDest = RnsDestination.destinationHash(peer, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val strangerDest = RnsDestination.destinationHash(stranger, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val peerHex = RelaisCryptoPrimitives.toHexLower(peerDest)
        val meDest = RnsDestination.destinationHash(me, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val storage = FakeStorage()
        storage.contacts[peerHex] = TrustVerdict.TRUSTED to "Gazelle"
        val nowMs = 1_700_001_000_000L
        val uc = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = nowMs })

        val telWithBattery = LxmfTelemetryCodec.encodeTelemetryField(
            LxmfTelemetryCodec.LocationTelemetry(48.8566, 2.3522, 35.0, 0.0, -1.0, 5.0, 1_700_000_900L, batteryPercent = 82),
        )

        // 1. Sideband text message piggybacking FIELD_TELEMETRY -> normal TEXT bubble + silent telemetry sample
        val textNotif = uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_900.0,
                title = "",
                content = "Salut",
                fields = mapOf(
                    LxmfConstants.FIELD_TELEMETRY to telWithBattery,
                    LxmfConstants.FIELD_ICON_APPEARANCE to listOf("account", byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6)),
                ),
            ),
        )
        assertNotNull(textNotif)
        assertEquals("Salut", textNotif!!.preview)
        assertEquals(1, storage.messages.size)
        assertEquals("TEXT", storage.messages[0].kind)
        assertEquals("Salut", storage.messages[0].body)
        assertEquals(1, storage.telemetrySamples.size)
        assertTrue(storage.telemetrySamples[0].metadataJson.contains("48.8566"))
        assertTrue(storage.telemetrySamples[0].metadataJson.contains("\"batt\":82"))

        // 2. Relais explicit location pin (blank content + FIELD_LOCATION_PIN) -> LOCATION bubble + telemetry sample
        storage.messages.clear()
        storage.telemetrySamples.clear()
        val pinNotif = uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_910.0,
                title = "",
                content = "",
                fields = mapOf(
                    LxmfConstants.FIELD_TELEMETRY to telWithBattery,
                    LxmfConstants.FIELD_LOCATION_PIN to 1,
                ),
            ),
        )
        assertNotNull(pinNotif)
        assertTrue(pinNotif!!.preview.startsWith("📍"))
        assertEquals(1, storage.messages.size)
        assertEquals("LOCATION", storage.messages[0].kind)
        assertTrue(storage.messages[0].metadataJson.contains("\"live\":false"))
        assertEquals(1, storage.telemetrySamples.size)

        // 3. Relais explicit location pin with caption -> LOCATION bubble preserving caption + telemetry sample
        storage.messages.clear()
        storage.telemetrySamples.clear()
        uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_920.0,
                title = "",
                content = "RDV ici",
                fields = mapOf(
                    LxmfConstants.FIELD_TELEMETRY to telWithBattery,
                    LxmfConstants.FIELD_LOCATION_PIN to true,
                ),
            ),
        )
        assertEquals(1, storage.messages.size)
        assertEquals("LOCATION", storage.messages[0].kind)
        assertEquals("RDV ici", storage.messages[0].body)
        assertTrue(storage.messages[0].metadataJson.contains("\"live\":false"))
        assertEquals(1, storage.telemetrySamples.size)

        // 4. Untrusted stranger sending silent telemetry -> ignored silently, no pending contact/bubble/sample
        storage.messages.clear()
        storage.telemetrySamples.clear()
        storage.pendingCreated.clear()
        val strangerNotif = uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = strangerDest,
                timestampSeconds = 1_700_000_930.0,
                title = "",
                content = "",
                fields = mapOf(LxmfConstants.FIELD_TELEMETRY to telWithBattery),
            ),
        )
        assertNull(strangerNotif)
        assertTrue(storage.pendingCreated.isEmpty())
        assertTrue(storage.messages.isEmpty())
        assertTrue(storage.telemetrySamples.isEmpty())

        // 5. Wiring invariants
        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val fieldBuilderSrc = File(mainSrc, "service/RelaisOutboundFieldBuilder.kt").readText()
        val dispatcherSrc = File(mainSrc, "service/RelaisOutboundDispatcher.kt").readText()
        val schemaSrc = File(mainSrc, "data/db/RelaisDatabaseSchema.kt").readText()
        val profileOverlaySrc = File(mainSrc, "ui/ContactProfileLocationOverlay.kt").readText()
        val profileRepoSrc = File(mainSrc, "data/repository/RelaisProfileAndSettingsQueryRepository.kt").readText()

        assertTrue(fieldBuilderSrc.contains("FIELD_LOCATION_PIN"))
        assertFalse(dispatcherSrc.contains("FIELD_LOCATION_PIN"))
        val dbVer = Regex("""const\s+val\s+DB_VERSION\s*=\s*(\d+)""").find(schemaSrc)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        assertTrue("Expected DB_VERSION >= 6, got $dbVer", dbVer >= 6)
        assertTrue(schemaSrc.contains("contact_telemetry_samples"))
        assertTrue(profileOverlaySrc.contains("uiState.contactTelemetry"))
        assertTrue(profileRepoSrc.contains("telemetryDao"))
    }

    @Test
    fun conversationShowsHeaderLocationIconAndDelegatesStopToDetailsScreens() {
        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val bannerFile = File(mainSrc, "features/messaging/presentation/ConversationTopBarContent.kt")
        val convScreenSrc = File(mainSrc, "features/messaging/presentation/ConversationScreen.kt").readText()
        val convHostSrc = File(mainSrc, "ui/RelaisConversationHost.kt").readText()
        val cardFile = File(mainSrc, "features/location/presentation/OutboundLiveLocationCard.kt")
        val profileSrc = File(mainSrc, "features/contacts/presentation/ContactProfileScreen.kt").readText()
        val groupInfoVmSrc = File(mainSrc, "features/groups/presentation/GroupInfoViewModel.kt").readText()
        val groupInfoSrc = File(mainSrc, "features/groups/presentation/GroupInfoScreen.kt").readText()
        val overlayHostSrc = File(mainSrc, "ui/RelaisOverlayHost.kt").readText()

        assertFalse("ConversationTopBarContent.kt must be removed", bannerFile.exists())
        assertFalse(convScreenSrc.contains("ConversationLiveLocationBanner"))
        assertFalse(convScreenSrc.contains("onStopLiveLocation"))
        val sharedConvSrc = File(
            findRepoRoot(),
            "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/components/SharedConversationComponents.kt",
        ).readText()
        assertTrue(convScreenSrc.contains("isSharingLiveLocation"))
        assertTrue(convScreenSrc.contains("SharedConversationHeader("))
        assertTrue(convScreenSrc.contains("R.string.location_sharing_badge_cd"))
        assertTrue(convScreenSrc.contains("relaisSharedTitle(conversationId)"))
        assertTrue(sharedConvSrc.contains("Icons.Default.MyLocation"))
        assertTrue(sharedConvSrc.contains("Color(0xFF22A06B)"))

        assertTrue("OutboundLiveLocationCard.kt must exist", cardFile.isFile)
        val cardSrc = cardFile.readText()
        assertTrue(cardSrc.contains("fun OutboundLiveLocationCard("))
        assertTrue(profileSrc.contains("OutboundLiveLocationCard("))
        assertTrue(groupInfoSrc.contains("OutboundLiveLocationCard("))

        assertTrue(groupInfoVmSrc.contains("activeOutboundLiveSession"))
        assertTrue(groupInfoVmSrc.contains("observeActiveLiveLocationSessions()"))
        assertTrue(groupInfoSrc.contains("activeOutboundLiveSession"))
        assertTrue(groupInfoSrc.contains("onStopLiveLocation"))
        assertTrue(overlayHostSrc.contains("activeOutboundLiveSession = groupState.activeOutboundLiveSession"))
        assertTrue(overlayHostSrc.contains("liveLocationCoordinator.stopSharing(group.groupId)"))

        assertTrue(convHostSrc.contains("isSharingLiveLocation = uiState.activeLiveSession != null"))
        assertTrue(convHostSrc.contains("onStopLiveSharing ="))
    }
}
