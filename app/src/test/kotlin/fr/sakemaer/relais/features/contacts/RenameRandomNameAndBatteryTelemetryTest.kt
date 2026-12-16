package fr.sakemaer.relais.features.contacts

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactRecord
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactsRepository
import fr.sakemaer.relais.features.contacts.domain.usecase.RenameContactUseCase
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrackBuilder
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySample
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.onboarding.domain.model.RandomDisplayNameGenerator
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class RenameRandomNameAndBatteryTelemetryTest {

    private class FakeContactsRepo : ContactsRepository {
        val map = LinkedHashMap<String, ContactRecord>()
        var renamed: Pair<String, String>? = null
        override fun getContact(destHash: String) = map[destHash.lowercase()]
        override fun listTrustedContacts() = map.values.toList()
        override fun listPendingRequests() = emptyList<ContactRecord>()
        override fun listBlockedContacts() = emptyList<ContactRecord>()
        override fun upsertTrustedContact(
            destHash: String,
            displayName: String,
            identityHash: String,
            publicKeyHex: String,
            verifiedAtMs: Long,
        ) {
            map[destHash.lowercase()] = ContactRecord(destHash.lowercase(), displayName, "", identityHash, publicKeyHex, TrustVerdict.TRUSTED, verifiedAtMs)
        }
        override fun setTrustState(destHash: String, trustVerdict: TrustVerdict) {}
        override fun deleteContactAndHistory(destHash: String) { map.remove(destHash.lowercase()) }
        override fun renameContact(destHash: String, newName: String) {
            val clean = destHash.lowercase()
            renamed = clean to newName
            map[clean]?.let { map[clean] = it.copy(displayName = newName) }
        }
    }

    private class FakeInboundStorage : InboundStoragePort {
        val contacts = HashMap<String, Pair<TrustVerdict?, String?>>()
        val messages = ArrayList<InboundMessageToPersist>()
        val telemetrySamples = ArrayList<InboundTelemetrySample>()
        override fun getPrivacySettings() = PrivacySettings()
        override fun getContactTrust(destHash: String) = contacts[destHash.lowercase()] ?: (null to null)
        override fun createPendingRequestContact(destHash: String, displayName: String) {}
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
    fun randomDisplayNameGeneratorReturnsTwoWordNamesRespectsExcludeAndDiversity() {
        val rng = Random(42)
        val frSeen = HashSet<String>()
        val enSeen = HashSet<String>()
        var prevFr: String? = null
        var prevEn: String? = null

        repeat(40) {
            val fr = RandomDisplayNameGenerator.generate(isFrench = true, exclude = prevFr, random = rng)
            val frParts = fr.split(' ')
            assertEquals("French name must have 2 words: '$fr'", 2, frParts.size)
            assertTrue(frParts.all { it.isNotBlank() && it[0].isUpperCase() })
            assertTrue("French name <= 40 chars: '$fr'", fr.length <= 40)
            if (prevFr != null) assertTrue("exclude must avoid immediate repeat: $fr", fr != prevFr)
            prevFr = fr
            frSeen.add(fr)

            val en = RandomDisplayNameGenerator.generate(isFrench = false, exclude = prevEn, random = rng)
            val enParts = en.split(' ')
            assertEquals("English name must have 2 words: '$en'", 2, enParts.size)
            assertTrue(enParts.all { it.isNotBlank() && it[0].isUpperCase() })
            assertTrue("English name <= 40 chars: '$en'", en.length <= 40)
            if (prevEn != null) assertTrue("exclude must avoid immediate repeat: $en", en != prevEn)
            prevEn = en
            enSeen.add(en)
        }
        assertTrue("Expected >= 10 unique FR names in 40 rolls, got ${frSeen.size}", frSeen.size >= 10)
        assertTrue("Expected >= 10 unique EN names in 40 rolls, got ${enSeen.size}", enSeen.size >= 10)
    }

    @Test
    fun renameContactUseCaseValidatesTrimsAndClampsAndUpdatesRepo() {
        val repo = FakeContactsRepo()
        val dest = "0123456789abcdef0123456789abcdef"
        repo.upsertTrustedContact(dest, "Gazelle")
        val uc = RenameContactUseCase(repo)

        assertFalse(uc.execute(dest, "   "))
        assertFalse(uc.execute("fedcba9876543210fedcba9876543210", "Valid Name"))

        val longName = "  " + "A".repeat(55) + "  "
        assertTrue(uc.execute(dest.uppercase(), longName))
        assertEquals(dest to "A".repeat(40), repo.renamed)
        assertEquals("A".repeat(40), repo.getContact(dest)?.displayName)
    }

    @Test
    fun batteryTelemetryEncodesDecodesPersistsAndParsesEndToEnd() {
        val tel = LxmfTelemetryCodec.LocationTelemetry(
            latitude = 48.8566,
            longitude = 2.3522,
            altitudeM = 35.0,
            speedMps = 0.0,
            bearingDeg = -1.0,
            accuracyM = 6.0,
            fixTimestampSec = 1_700_000_500L,
            batteryPercent = 73,
            batteryCharging = true,
        )
        val packed = LxmfTelemetryCodec.encodeTelemetryField(tel)
        val unpackedMap = MinimalMsgPack.unpack(packed) as Map<*, *>
        val battRaw = unpackedMap[LxmfTelemetryCodec.SID_BATTERY.toLong()] ?: unpackedMap[LxmfTelemetryCodec.SID_BATTERY]
        val battList = battRaw as List<*>
        assertEquals("Sideband Battery.pack uses 3 elements [pct, charging, temp]", 3, battList.size)
        assertEquals(73.0, (battList[0] as Number).toDouble(), 0.01)
        assertEquals(true, battList[1])
        assertNull(battList[2])

        val decoded = LxmfTelemetryCodec.decodeSingleSnapshot(packed)!!
        assertEquals(73, decoded.batteryPercent)
        assertEquals(true, decoded.batteryCharging)

        // ProcessInboundLxmfUseCase persists batt/chg when present and omits when absent
        val peer = RnsIdentity.generate()
        val me = RnsIdentity.generate()
        val peerDest = RnsDestination.destinationHash(peer, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val peerHex = RelaisCryptoPrimitives.toHexLower(peerDest)
        val meDest = RnsDestination.destinationHash(me, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val storage = FakeInboundStorage()
        storage.contacts[peerHex] = TrustVerdict.TRUSTED to "Gazelle"
        val nowMs = 1_700_001_000_000L
        val uc = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = nowMs })

        uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_500.0,
                title = "",
                content = "",
                fields = mapOf(LxmfConstants.FIELD_TELEMETRY to packed),
            ),
        )
        assertTrue(storage.messages.isEmpty())
        val metaWithBatt = storage.telemetrySamples.last().metadataJson
        assertTrue(metaWithBatt.contains("\"batt\":73"))
        assertTrue(metaWithBatt.contains("\"chg\":true"))

        val ptWithBatt = ContactLocationTrackBuilder.parseMetadataJson(metaWithBatt, nowMs, nowMs)!!
        assertEquals(73, ptWithBatt.batteryPercent)
        assertEquals(true, ptWithBatt.batteryCharging)

        val noBattPacked = LxmfTelemetryCodec.encodeTelemetryField(tel.copy(batteryPercent = null, batteryCharging = null))
        uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_600.0,
                title = "",
                content = "",
                fields = mapOf(LxmfConstants.FIELD_TELEMETRY to noBattPacked),
            ),
        )
        assertTrue(storage.messages.isEmpty())
        val metaNoBatt = storage.telemetrySamples.last().metadataJson
        assertFalse(metaNoBatt.contains("\"batt\""))
        val ptNoBatt = ContactLocationTrackBuilder.parseMetadataJson(metaNoBatt, nowMs, nowMs)!!
        assertNull(ptNoBatt.batteryPercent)
    }

    @Test
    fun uiScreensWireRandomNameRegenContactRenameAndBatteryOnMap() {
        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")

        val onboardingSrc = File(mainSrc, "features/onboarding/presentation/OnboardingScreen.kt").readText()
        val settingsSrc = File(mainSrc, "features/settings/presentation/SettingsScreen.kt").readText()
        val profileSrc = File(mainSrc, "features/contacts/presentation/ContactProfileScreen.kt").readText()
        val mapDialogSrc = File(mainSrc, "features/location/presentation/ContactLocationMapDialog.kt").readText()
        val coordinatorSrc = File(mainSrc, "features/location/data/LiveLocationCoordinator.kt").readText()

        assertTrue(
            onboardingSrc.contains("RandomDisplayNameGenerator.generate") &&
                onboardingSrc.contains("action_generate_random_name"),
        )
        assertTrue(
            settingsSrc.contains("RandomDisplayNameGenerator.generate") &&
                settingsSrc.contains("action_generate_random_name"),
        )
        assertTrue(
            profileSrc.contains("onRename") &&
                profileSrc.contains("SharedContactProfileScreen("),
        )
        assertTrue(
            mapDialogSrc.contains("batteryPercent"),
        )
        assertTrue(
            coordinatorSrc.contains("readBatteryStatus()"),
        )
    }

    @Test
    fun contactCustomAliasPreservesAnnouncedNameAndEditUiContract() {
        val repo = FakeContactsRepo()
        val dest = "0123456789abcdef0123456789abcdef"
        repo.upsertTrustedContact(dest, "Gazelle")
        val uc = RenameContactUseCase(repo)

        assertFalse(uc.execute(dest, "   "))
        assertTrue(uc.execute(dest, "Alice Bureau"))
        assertEquals(dest to "Alice Bureau", repo.renamed)
        assertTrue(uc.clearCustomName(dest))
        assertEquals(dest to "", repo.renamed)

        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val schemaSrc = File(mainSrc, "data/db/RelaisDatabaseSchema.kt").readText()
        val modelsSrc = File(mainSrc, "data/db/RelaisDbModels.kt").readText()
        val daoSrc = File(mainSrc, "data/db/ContactsAndGroupsDao.kt").readText()
        val profileSrc = File(mainSrc, "features/contacts/presentation/ContactProfileScreen.kt").readText()
        val sharedScreensDir = File(findRepoRoot(), "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens")
        val sharedProfileSrc = File(sharedScreensDir, "SharedContactProfileScreen.kt").readText()
        val dialogsSrc = File(sharedScreensDir, "SharedContactProfileDialogs.kt").readText()
        val engineSrc = File(mainSrc, "service/RelaisNodeEngineCoordinator.kt").readText()

        val dbVer = Regex("""const\s+val\s+DB_VERSION\s*=\s*(\d+)""").find(schemaSrc)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        assertTrue(
            "RelaisDatabaseSchema must bump DB_VERSION >= 5 with custom_name migration",
            dbVer >= 5 &&
                schemaSrc.contains("custom_name") &&
                schemaSrc.contains("oldVersion < 5"),
        )
        assertTrue(
            "ContactRow must expose announcedName and customName",
            modelsSrc.contains("announcedName") && modelsSrc.contains("customName"),
        )
        assertTrue(
            "ContactsAndGroupsDao must store alias in custom_name and provide updateAnnouncedNameIfKnown",
            daoSrc.contains("put(\"custom_name\"") && daoSrc.contains("fun updateAnnouncedNameIfKnown("),
        )
        assertTrue(
            "SharedContactProfileScreen must place Edit button in TopAppBar actions and show published name",
            profileSrc.contains("SharedContactProfileScreen(") &&
                sharedProfileSrc.contains("actions = {") &&
                sharedProfileSrc.contains("Icons.Default.Edit") &&
                sharedProfileSrc.contains("contact_announced_name_sub") &&
                sharedProfileSrc.contains("SharedRenameContactDialog("),
        )
        assertFalse(
            "SharedContactProfileDialogs must NOT show random-name generator (reserved for Onboarding and Profile)",
            dialogsSrc.contains("RandomDisplayNameGenerator") || dialogsSrc.contains("Icons.Default.Casino"),
        )
        assertTrue(
            "RelaisNodeEngineCoordinator must sync announced display names into contacts",
            engineSrc.contains("updateAnnouncedNameIfKnown("),
        )
    }
}
