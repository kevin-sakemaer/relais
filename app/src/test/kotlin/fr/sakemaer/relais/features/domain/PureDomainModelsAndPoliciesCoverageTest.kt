package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.features.backup.domain.BackupContactEntry
import fr.sakemaer.relais.features.backup.domain.BackupGroupEntry
import fr.sakemaer.relais.features.backup.domain.BackupGroupMemberEntry
import fr.sakemaer.relais.features.backup.domain.RelaisBackupCodec
import fr.sakemaer.relais.features.backup.domain.RelaisBackupPayload
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.contacts.domain.usecase.AcceptMessageRequestUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.AddOrUpdateContactUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactCardSenderPort
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactRecord
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactsRepository
import fr.sakemaer.relais.features.contacts.domain.usecase.IntroduceTwoContactsUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.ShareContactCardUseCase
import fr.sakemaer.relais.features.advanced.domain.model.AnnounceModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceStatusModel
import fr.sakemaer.relais.features.advanced.domain.model.NomadBookmarkModel
import fr.sakemaer.relais.features.calls.domain.model.CallHistoryModel
import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupMembershipStatus
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.groups.domain.usecase.GroupMemberInfo
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageConversationType
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageRequestPreview
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.settings.domain.model.AppSettingsSnapshot
import fr.sakemaer.relais.features.settings.domain.repository.NomadPageResult
import fr.sakemaer.relais.features.groups.domain.usecase.GroupsRepository
import fr.sakemaer.relais.features.groups.domain.usecase.RespondToGroupInviteUseCase
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrackBuilder
import fr.sakemaer.relais.features.location.domain.model.LiveLocationDuration
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.location.domain.usecase.LiveLocationSessionRepository
import fr.sakemaer.relais.features.location.domain.usecase.ManageLiveLocationSessionUseCase
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionFlowPolicy
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionStep
import fr.sakemaer.relais.features.onboarding.domain.model.RandomDisplayNameGenerator
import fr.sakemaer.relais.features.onboarding.domain.usecase.CompleteOnboardingUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.InboundGroupDecision
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.features.privacy.domain.policy.InboundTrustPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PureDomainModelsAndPoliciesCoverageTest {

    @Test
    fun locationDurationAndTrackAndSessionMarkSentCoverAllRemainingLines() {
        val bounded = LiveLocationSession("c1", false, 1_000L, 10_000L, 0L, true)
        assertEquals(6_000L, bounded.remainingMsAt(4_000L))
        assertEquals(0L, bounded.remainingMsAt(20_000L))
        val unlimited = LiveLocationSession("c2", false, 1_000L, null, 0L, true)
        assertNull(unlimited.remainingMsAt(4_000L))

        val now = System.currentTimeMillis()
        val track = ContactLocationTrackBuilder.buildTrackWithFallback(
            last24hSamples = emptyList(),
            latestFallback = """{"lat":48.85,"lon":2.35,"ts":${now / 1000L}}""" to now,
        )
        assertEquals(1, track.pointsChronological.size)

        var stored: LiveLocationSession? = null
        val repo = object : LiveLocationSessionRepository {
            override fun listActiveSessions() = listOfNotNull(stored)
            override fun upsertSession(session: LiveLocationSession) { stored = session }
            override fun deactivateSession(conversationId: String) { stored = null }
        }
        val uc = ManageLiveLocationSessionUseCase(repo)
        val started = uc.startSession("peer", false, LiveLocationDuration.FIFTEEN_MIN, 1_000L)
        val updated = uc.markSent(started, 2_500L)
        assertEquals(2_500L, updated.lastSentMs)
        assertEquals(2_500L, stored?.lastSentMs)
    }

    @Test
    fun onboardingUseCasePermissionHintsAndRandomNameCoverAllRemainingLines() {
        var prepared = false
        var completed = false
        val failRepo = object : fr.sakemaer.relais.features.onboarding.domain.usecase.OnboardingRepository {
            override fun ensureLocalIdentity(displayName: String, avatarPath: String) = false
            override fun completeOnboarding(displayName: String, avatarPath: String) { completed = true }
        }
        val failUc = CompleteOnboardingUseCase(failRepo)
        assertFalse(failUc.prepareIdentity("   "))
        assertFalse(failUc.prepareIdentity("Alice"))
        assertFalse(failUc.execute("   "))
        assertFalse(failUc.execute("Alice"))
        assertFalse(completed)

        val okRepo = object : fr.sakemaer.relais.features.onboarding.domain.usecase.OnboardingRepository {
            override fun ensureLocalIdentity(displayName: String, avatarPath: String): Boolean {
                prepared = true
                return true
            }
            override fun completeOnboarding(displayName: String, avatarPath: String) { completed = true }
        }
        val okUc = CompleteOnboardingUseCase(okRepo)
        assertTrue(okUc.prepareIdentity("  Alice  "))
        assertTrue(prepared)
        assertTrue(okUc.execute("  Alice  "))
        assertTrue(completed)

        assertTrue(OnboardingPermissionFlowPolicy.opensAndroidSettings(OnboardingPermissionStep.FULL_SCREEN_CALLS, 34))
        assertTrue(OnboardingPermissionFlowPolicy.opensAndroidSettings(OnboardingPermissionStep.CALL_OVERLAY, 26))
        assertTrue(OnboardingPermissionFlowPolicy.opensAndroidSettings(OnboardingPermissionStep.BACKGROUND_LOCATION, 30))
        assertFalse(OnboardingPermissionFlowPolicy.opensAndroidSettings(OnboardingPermissionStep.BACKGROUND_LOCATION, 29))
        assertFalse(OnboardingPermissionFlowPolicy.opensAndroidSettings(OnboardingPermissionStep.CAMERA, 35))

        // Default arguments on RandomDisplayNameGenerator.generate() + retry loop when matching exclude
        assertTrue(RandomDisplayNameGenerator.generate().contains(' '))
        val scriptedRng = object : Random() {
            private val seq = intArrayOf(0, 0, 0, 0, 1, 1)
            private var idx = 0
            override fun nextBits(bitCount: Int): Int = 0
            override fun nextInt(until: Int): Int = seq[idx++ % seq.size] % until
        }
        val first = RandomDisplayNameGenerator.generate(isFrench = false, random = scriptedRng)
        val rngForRetry = object : Random() {
            private val seq = intArrayOf(0, 0, 0, 0, 1, 1)
            private var idx = 0
            override fun nextBits(bitCount: Int): Int = 0
            override fun nextInt(until: Int): Int = seq[idx++ % seq.size] % until
        }
        val second = RandomDisplayNameGenerator.generate(isFrench = false, exclude = first, random = rngForRetry)
        assertTrue(second != first)
    }

    @Test
    fun backupCodecDefaultIterationsAndGroupDeclineAndGroupNonMemberPolicyCovered() {
        val id = RnsIdentity.generate()
        val payload = RelaisBackupPayload(
            displayName = "Camille",
            privateKeyHex = RelaisCryptoPrimitives.toHexLower(id.getPrivateKeyBytes()),
            contacts = listOf(BackupContactEntry("aa".repeat(16), "Bob", "bb".repeat(16), "cc".repeat(64), "TRUSTED")),
            groups = listOf(BackupGroupEntry("dd".repeat(16), "Team", listOf(BackupGroupMemberEntry("aa".repeat(16), "Bob", "")))),
        )
        val encrypted = RelaisBackupCodec.encrypt(payload, "secret-pass".toCharArray())
        val decrypted = RelaisBackupCodec.decrypt(encrypted, "secret-pass".toCharArray())
        assertNotNull(decrypted)
        assertEquals("Camille", decrypted!!.displayName)
        id.wipe()

        var declinedGroupId: String? = null
        val groupsRepo = object : GroupsRepository {
            override fun getLocalIdentityInfo(): Triple<String, String, String>? = null
            override fun createJoinedGroup(groupIdHex: String, name: String, members: List<GroupMemberInfo>) {}
            override fun setGroupMembershipState(groupIdHex: String, state: GroupMembershipVerdict) {}
            override fun renameGroup(groupIdHex: String, newName: String) {}
            override fun addMembers(groupIdHex: String, members: List<GroupMemberInfo>) {}
            override fun listActiveMembers(groupIdHex: String) = emptyList<GroupMemberInfo>()
            override fun deleteGroupAndMessages(groupIdHex: String) { declinedGroupId = groupIdHex }
            override fun sendGroupControl(envelope: LxmfGroupCodec.GroupEnvelope, targetDests: List<String>) {}
        }
        RespondToGroupInviteUseCase(groupsRepo).decline("abcd")
        assertEquals("abcd", declinedGroupId)

        assertEquals(
            InboundGroupDecision.DROP_SILENTLY,
            InboundTrustPolicy.evaluateGroupEnvelope(
                senderTrust = TrustVerdict.TRUSTED,
                existingGroupState = GroupMembershipVerdict.JOINED,
                senderIsMemberOfGroup = false,
                action = LxmfGroupCodec.GroupAction.MESSAGE,
            ),
        )
    }

    @Test
    fun contactUseCasesAndDefaultRepoMethodsCoverAllBranches() = runBlocking {
        val contacts = LinkedHashMap<String, ContactRecord>()
        var trustChanged: Pair<String, TrustVerdict>? = null
        var deleted: String? = null
        val repo = object : ContactsRepository {
            override fun getContact(destHash: String) = contacts[destHash.lowercase()]
            override fun listTrustedContacts() = contacts.values.toList()
            override fun listPendingRequests() = emptyList<ContactRecord>()
            override fun listBlockedContacts() = emptyList<ContactRecord>()
            override fun upsertTrustedContact(
                destHash: String,
                displayName: String,
                identityHash: String,
                publicKeyHex: String,
                verifiedAtMs: Long,
            ) {
                contacts[destHash.lowercase()] = ContactRecord(
                    destHash.lowercase(), displayName, "", identityHash, publicKeyHex, TrustVerdict.TRUSTED, verifiedAtMs,
                )
            }
            override fun setTrustState(destHash: String, trustVerdict: TrustVerdict) {
                trustChanged = destHash to trustVerdict
            }
            override fun deleteContactAndHistory(destHash: String) {
                deleted = destHash
                contacts.remove(destHash.lowercase())
            }
        }
        // Exercise default no-op renameContact on interface
        repo.renameContact("0123", "noop")

        val dest1 = "0123456789abcdef0123456789abcdef"
        val dest2 = "fedcba9876543210fedcba9876543210"
        val addUc = AddOrUpdateContactUseCase(repo)

        // Fallback to destHash.take(8) then existing displayName when URI has no name
        val addedHex = addUc.executeFromQrOrUri(dest1)!!
        assertEquals(dest1.take(8), addedHex.displayName)
        addUc.upsertExistingNameHelper(repo, dest1, "ExistingBob")
        val updatedHex = addUc.executeFromQrOrUri(dest1)!!
        assertEquals("ExistingBob", updatedHex.displayName)

        // executeDirect branches
        assertNull(addUc.executeDirect("bad-hex", "Name"))
        val bobId = RnsIdentity.generate()
        val bobDest = RelaisCryptoPrimitives.toHexLower(
            fr.sakemaer.relais.reticulum.rns.RnsDestination.destinationHash(
                bobId,
                fr.sakemaer.relais.reticulum.lxmf.LxmfConstants.APP_NAME,
                fr.sakemaer.relais.reticulum.lxmf.LxmfConstants.ASPECT_DELIVERY,
            ),
        )
        val bobPk = RelaisCryptoPrimitives.toHexLower(bobId.publicKey)
        val directDefault = addUc.executeDirect(bobDest, "   ")!!
        assertEquals(bobDest.take(8), directDefault.displayName)
        assertEquals("", directDefault.publicKeyHex)
        val directVerified = addUc.executeDirect(bobDest, "Bob", publicKeyHex = bobPk, identityHash = "ID1")!!
        assertEquals(bobPk, directVerified.publicKeyHex)
        assertEquals("id1", directVerified.identityHash)
        val directMismatchedPk = addUc.executeDirect(dest2, "Charlie", publicKeyHex = bobPk)!!
        assertEquals("", directMismatchedPk.publicKeyHex)

        // Accept / Block / Delete
        val reqUc = AcceptMessageRequestUseCase(repo)
        reqUc.accept(dest1)
        assertEquals(dest1 to TrustVerdict.TRUSTED, trustChanged)
        reqUc.block(dest1)
        assertEquals(dest1 to TrustVerdict.BLOCKED, trustChanged)
        reqUc.delete(dest1)
        assertEquals(dest1, deleted)

        // ShareContactCardUseCase & IntroduceTwoContactsUseCase
        val sentCards = ArrayList<Pair<String, LxmfContactCardCodec.ContactCardPayload>>()
        val sender = object : ContactCardSenderPort {
            override suspend fun sendContactCard(
                recipientDestHash: String,
                card: LxmfContactCardCodec.ContactCardPayload,
            ): Boolean {
                sentCards += recipientDestHash to card
                return true
            }
        }
        val shareUc = ShareContactCardUseCase(repo, sender)
        assertFalse(shareUc.execute(dest2, "missing_dest"))
        assertTrue(shareUc.execute(dest2, bobDest))
        assertTrue(shareUc.execute(dest2, dest2, introNote = "  Hi  "))
        assertEquals(bobPk, sentCards[0].second.publicKeyHex)
        assertNull(sentCards[1].second.publicKeyHex)

        val introUc = IntroduceTwoContactsUseCase(repo, sender)
        assertFalse(introUc.execute("missing_a", dest2).bothSucceeded)
        assertFalse(introUc.execute(bobDest, "missing_b").bothSucceeded)
        assertTrue(introUc.execute(bobDest, dest2).bothSucceeded)
        assertTrue(LxmaUriCodec.normalizeDestHashHex(bobDest) != null)
        bobId.wipe()
    }

    private fun AddOrUpdateContactUseCase.upsertExistingNameHelper(
        repo: ContactsRepository,
        dest: String,
        name: String,
    ) {
        repo.upsertTrustedContact(dest, name)
    }

    @Test
    fun pureDomainDtosAndEnumsCoverEveryPropertyAndVariant() {
        assertEquals(3, ContactTrustLevel.entries.size)
        val contact = ContactModel("d", "Name", "", "id", "pk", ContactTrustLevel.TRUSTED, 1L, 2L, 3L, true, "Name", "")
        assertEquals("Name", contact.displayName)

        assertEquals(3, GroupMembershipStatus.entries.size)
        val group = GroupModel("g1", "Team", "", GroupMembershipStatus.JOINED, "inv", 1L, 2L, false)
        assertEquals("g1", group.groupId)
        val member = GroupMemberModel("g1", "d", "Name", "pk", true)
        assertTrue(member.active)

        assertEquals(2, MessageConversationType.entries.size)
        assertEquals(8, MessageContentKind.entries.size)
        assertEquals(7, MessageDeliveryStatus.entries.size)
        val msg = MessageModel(
            messageHash = "h",
            conversationId = "d",
            conversationType = MessageConversationType.DIRECT,
            senderDestHash = "d",
            outgoing = true,
            body = "hi",
            messageKind = MessageContentKind.TEXT,
            deliveryStatus = MessageDeliveryStatus.DELIVERED,
            attachmentPath = "",
            attachmentMime = "",
            attachmentName = "",
            attachmentSizeBytes = 0L,
            mediaDurationMs = 0L,
            metadataJson = "",
            replyToHash = "",
            replyQuote = "",
            timestampMs = 1L,
            readAtMs = 2L,
            deliveredAtMs = 3L,
            peerReadAtMs = 4L,
        )
        assertEquals("hi", msg.body)
        val reaction = MessageReactionModel("h", "d", "d", "👍", 5L)
        assertEquals("👍", reaction.emoji)
        val settings = ConversationSettings("d", false, true, false, 6L)
        assertTrue(settings.pinned)
        val preview = ConversationPreview("d", MessageConversationType.DIRECT, msg, 1)
        assertEquals(1, preview.unreadCount)
        val req = MessageRequestPreview(contact, "hello", false)
        assertEquals("hello", req.previewText)

        val call = CallHistoryModel(1L, "d", "id", "Name", "INCOMING", 10L, 5, "ENDED", false)
        assertEquals(5, call.durationSec)

        val cfg = InterfaceConfigModel("i", "TCP_CLIENT", "N", true, "h", 4242, "r", "", 868L, 125L, 14, 8, 5)
        assertEquals(4242, cfg.port)
        val status = InterfaceStatusModel("i", "N", "TCP_CLIENT", true, 1L, 2L, null)
        assertTrue(status.online)
        val announce = AnnounceModel("d", "id", "pk", "N", "lxmf", 1, "TCP", 9L)
        assertEquals("lxmf", announce.aspect)
        val bookmark = NomadBookmarkModel("n", "/p", "T", 8L)
        assertEquals("/p", bookmark.path)

        val appSettings = AppSettingsSnapshot(
            displayName = "Relais",
            lxmfDestHash = "d",
            identityHash = "id",
            publicKeyHex = "pk",
            onboardingDone = true,
            themeModeCode = "system",
            dynamicColors = true,
            liveLocationInterval = LiveLocationInterval.ONE_MIN,
            privacySettings = PrivacySettings(),
            ecoEnergyMode = false,
            propagationMode = "auto",
            propagationNode = "",
            callModeId = 0,
            callProfileId = 0,
        )
        assertTrue(appSettings.onboardingDone)

        val nomadResult = NomadPageResult(true, "n:/p", "n", "# Hi", null)
        assertTrue(nomadResult.ok)
    }
}
