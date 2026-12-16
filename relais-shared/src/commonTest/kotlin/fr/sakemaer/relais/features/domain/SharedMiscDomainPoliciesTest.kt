package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.advanced.domain.AnnounceActionState
import fr.sakemaer.relais.features.advanced.domain.classifyAnnounceAspect
import fr.sakemaer.relais.features.advanced.domain.resolveAnnounceActionState
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.features.media.domain.model.SharedMediaFilter
import fr.sakemaer.relais.features.media.domain.model.SharedMediaFilterPolicy
import fr.sakemaer.relais.features.onboarding.domain.model.RandomDisplayNameGenerator
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.InboundCallDecision
import fr.sakemaer.relais.features.privacy.domain.model.InboundGroupDecision
import fr.sakemaer.relais.features.privacy.domain.model.InboundMessageDecision
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.features.privacy.domain.policy.InboundTrustPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.nomad.NomadNetClient
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SharedMiscDomainPoliciesTest {

    @Test
    fun privacySettingsAndInboundTrustPolicy() {
        val closed = PrivacySettings()
        val open = PrivacySettings(allowUnknownMessages = true, allowUnknownCalls = true, typingIndicatorsEnabled = true)

        assertEquals(InboundMessageDecision.ACCEPT_INBOX, InboundTrustPolicy.evaluateDirectMessage(TrustVerdict.TRUSTED, closed))
        assertEquals(InboundMessageDecision.DROP_SILENTLY, InboundTrustPolicy.evaluateDirectMessage(TrustVerdict.BLOCKED, open))
        assertEquals(InboundMessageDecision.ACCEPT_REQUEST_INBOX, InboundTrustPolicy.evaluateDirectMessage(TrustVerdict.REQUEST_PENDING, closed))
        assertEquals(InboundMessageDecision.ACCEPT_UNKNOWN_INBOX, InboundTrustPolicy.evaluateDirectMessage(TrustVerdict.REQUEST_PENDING, open))
        assertEquals(InboundMessageDecision.CREATE_REQUEST_INBOX, InboundTrustPolicy.evaluateDirectMessage(null, closed))
        assertEquals(InboundMessageDecision.ACCEPT_UNKNOWN_INBOX, InboundTrustPolicy.evaluateDirectMessage(null, open))

        assertEquals(InboundCallDecision.RING_CONTACT, InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.TRUSTED, closed))
        assertEquals(InboundCallDecision.DROP_SILENTLY, InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.BLOCKED, open))
        assertEquals(InboundCallDecision.DROP_SILENTLY, InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.REQUEST_PENDING, closed))
        assertEquals(InboundCallDecision.RING_UNKNOWN, InboundTrustPolicy.evaluateIncomingCall(null, open))

        assertEquals(
            InboundGroupDecision.DROP_SILENTLY,
            InboundTrustPolicy.evaluateGroupEnvelope(TrustVerdict.BLOCKED, GroupMembershipVerdict.JOINED, true, LxmfGroupCodec.GroupAction.MESSAGE),
        )
        assertEquals(
            InboundGroupDecision.CREATE_OR_UPDATE_INVITE,
            InboundTrustPolicy.evaluateGroupEnvelope(TrustVerdict.TRUSTED, GroupMembershipVerdict.INVITED, false, LxmfGroupCodec.GroupAction.INVITE),
        )
        assertEquals(
            InboundGroupDecision.DROP_SILENTLY,
            InboundTrustPolicy.evaluateGroupEnvelope(TrustVerdict.TRUSTED, GroupMembershipVerdict.LEFT, false, LxmfGroupCodec.GroupAction.INVITE),
        )
        assertEquals(
            InboundGroupDecision.ACCEPT_GROUP_MESSAGE,
            InboundTrustPolicy.evaluateGroupEnvelope(null, GroupMembershipVerdict.JOINED, true, LxmfGroupCodec.GroupAction.MEMBER_LEAVE),
        )
        assertEquals(
            InboundGroupDecision.DROP_SILENTLY,
            InboundTrustPolicy.evaluateGroupEnvelope(TrustVerdict.TRUSTED, GroupMembershipVerdict.JOINED, false, LxmfGroupCodec.GroupAction.RENAME),
        )
    }

    @Test
    fun callHistoryRecordPolicy() {
        assertEquals(CallHistoryRecordPolicy.DIR_OUTGOING, CallHistoryRecordPolicy.resolveDirection(false, true))
        assertEquals(CallHistoryRecordPolicy.DIR_INCOMING, CallHistoryRecordPolicy.resolveDirection(true, true))
        assertEquals(CallHistoryRecordPolicy.DIR_MISSED, CallHistoryRecordPolicy.resolveDirection(true, false))
        assertFalse(CallHistoryRecordPolicy.isInitiallyRead(CallHistoryRecordPolicy.DIR_MISSED))
        assertTrue(CallHistoryRecordPolicy.isInitiallyRead(CallHistoryRecordPolicy.DIR_INCOMING))
        assertEquals(0, CallHistoryRecordPolicy.resolveDurationSec(false, 1000L, 5000L))
        assertEquals(0, CallHistoryRecordPolicy.resolveDurationSec(true, 0L, 5000L))
        assertEquals(0, CallHistoryRecordPolicy.resolveDurationSec(true, 5000L, 4000L))
        assertEquals(1, CallHistoryRecordPolicy.resolveDurationSec(true, 5000L, 5200L))
        assertEquals("Alice", CallHistoryRecordPolicy.resolveDisplayLabel(" Alice ", "1234567890", "abcdef0123"))
        assertEquals("12345678", CallHistoryRecordPolicy.resolveDisplayLabel(" ", "1234567890", "abcdef0123"))
        assertEquals("abcdef01", CallHistoryRecordPolicy.resolveDisplayLabel(null, "", "abcdef0123"))
    }

    @Test
    fun announceClassificationAndSharedMediaFilterAndRandomNames() {
        val id = RnsIdentity.generate()
        val lxmfHash = RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val propHash = RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
        val nomadHash = RnsDestination.destinationHash(id, NomadNetClient.APP_NAME, NomadNetClient.ASPECT_NODE)
        val callHash = RnsDestination.destinationHash(id, LxstConstants.APP_NAME, LxstConstants.ASPECT_TELEPHONY)

        assertEquals("lxmf.delivery", classifyAnnounceAspect(id, lxmfHash))
        assertEquals("lxmf.propagation", classifyAnnounceAspect(id, propHash))
        assertEquals("nomadnetwork.node", classifyAnnounceAspect(id, nomadHash))
        assertEquals("lxst.telephony", classifyAnnounceAspect(id, callHash))
        assertEquals("other", classifyAnnounceAspect(id, ByteArray(16)))

        assertEquals(AnnounceActionState.ALREADY_CONTACT, resolveAnnounceActionState("lxmf.delivery", "AA", setOf("aa"), ""))
        assertEquals(AnnounceActionState.ADD_CONTACT, resolveAnnounceActionState("lxmf.delivery", "bb", setOf("aa"), ""))
        assertEquals(AnnounceActionState.ACTIVE_PROPAGATION, resolveAnnounceActionState("lxmf.propagation", "CC", emptySet(), "cc"))
        assertEquals(AnnounceActionState.USE_PROPAGATION, resolveAnnounceActionState("lxmf.propagation", "dd", emptySet(), "cc"))
        assertEquals(AnnounceActionState.OPEN_NOMADNET, resolveAnnounceActionState("nomadnetwork.node", "ee", emptySet(), ""))
        assertEquals(AnnounceActionState.NONE, resolveAnnounceActionState("other", "ff", emptySet(), ""))

        assertTrue(SharedMediaFilterPolicy.matches("file", "pic.png", "image/png", SharedMediaFilter.PHOTOS))
        assertTrue(SharedMediaFilterPolicy.matches("video", "v.mp4", "video/mp4", SharedMediaFilter.VIDEOS))
        assertTrue(SharedMediaFilterPolicy.matches("audio", "a.ogg", "audio/ogg", SharedMediaFilter.VOICE))
        assertTrue(SharedMediaFilterPolicy.matches("file", "a.pdf", "application/pdf", SharedMediaFilter.FILES))
        assertTrue(SharedMediaFilterPolicy.matches("location", "", "", SharedMediaFilter.LOCATIONS))
        assertTrue(SharedMediaFilterPolicy.matches("IMAGE", SharedMediaFilter.ALL))
        assertFalse(SharedMediaFilterPolicy.matches("TEXT", SharedMediaFilter.ALL))

        val frName = RandomDisplayNameGenerator.generate(isFrench = true, random = Random(1))
        val enName = RandomDisplayNameGenerator.generate(isFrench = false, random = Random(2))
        assertTrue(frName.contains(' '))
        assertTrue(enName.contains(' '))
        // Trigger retry branch by excluding exact first roll for seed 1
        RandomDisplayNameGenerator.generate(isFrench = true, exclude = frName, random = Random(1))
        // Default params check
        assertTrue(RandomDisplayNameGenerator.generate().contains(' '))
    }
}
