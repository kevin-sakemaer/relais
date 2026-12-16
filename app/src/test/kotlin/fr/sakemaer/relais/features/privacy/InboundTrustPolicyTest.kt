package fr.sakemaer.relais.features.privacy

import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.InboundCallDecision
import fr.sakemaer.relais.features.privacy.domain.model.InboundGroupDecision
import fr.sakemaer.relais.features.privacy.domain.model.InboundMessageDecision
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.features.privacy.domain.policy.InboundTrustPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class InboundTrustPolicyTest {

    @Test
    fun defaultsHaveBothUnknownSwitchesOff() {
        val defaults = PrivacySettings()
        assertFalse(defaults.allowUnknownMessages)
        assertFalse(defaults.allowUnknownCalls)
    }

    @Test
    fun unknownMessagesRouteToRequestsWhenOffAndToInboxWhenOn() {
        val off = PrivacySettings(allowUnknownMessages = false, allowUnknownCalls = false)
        assertEquals(InboundMessageDecision.CREATE_REQUEST_INBOX, InboundTrustPolicy.evaluateDirectMessage(null, off))
        assertEquals(InboundMessageDecision.ACCEPT_REQUEST_INBOX, InboundTrustPolicy.evaluateDirectMessage(TrustVerdict.REQUEST_PENDING, off))
        assertEquals(InboundMessageDecision.ACCEPT_INBOX, InboundTrustPolicy.evaluateDirectMessage(TrustVerdict.TRUSTED, off))
        assertEquals(InboundMessageDecision.DROP_SILENTLY, InboundTrustPolicy.evaluateDirectMessage(TrustVerdict.BLOCKED, off))

        val on = PrivacySettings(allowUnknownMessages = true, allowUnknownCalls = false)
        assertEquals(InboundMessageDecision.ACCEPT_UNKNOWN_INBOX, InboundTrustPolicy.evaluateDirectMessage(null, on))
        assertEquals(InboundMessageDecision.ACCEPT_UNKNOWN_INBOX, InboundTrustPolicy.evaluateDirectMessage(TrustVerdict.REQUEST_PENDING, on))
        assertEquals(InboundMessageDecision.ACCEPT_INBOX, InboundTrustPolicy.evaluateDirectMessage(TrustVerdict.TRUSTED, on))
        assertEquals(InboundMessageDecision.DROP_SILENTLY, InboundTrustPolicy.evaluateDirectMessage(TrustVerdict.BLOCKED, on))
    }

    @Test
    fun unknownCallsAreDroppedSilentlyWhenOffAndRingAsUnknownWhenOn() {
        val off = PrivacySettings(allowUnknownMessages = true, allowUnknownCalls = false)
        assertEquals(InboundCallDecision.DROP_SILENTLY, InboundTrustPolicy.evaluateIncomingCall(null, off))
        assertEquals(InboundCallDecision.DROP_SILENTLY, InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.REQUEST_PENDING, off))
        assertEquals(InboundCallDecision.RING_CONTACT, InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.TRUSTED, off))

        val on = PrivacySettings(allowUnknownMessages = false, allowUnknownCalls = true)
        assertEquals(InboundCallDecision.RING_UNKNOWN, InboundTrustPolicy.evaluateIncomingCall(null, on))
        assertEquals(InboundCallDecision.RING_UNKNOWN, InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.REQUEST_PENDING, on))
        assertEquals(InboundCallDecision.DROP_SILENTLY, InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.BLOCKED, on))
    }

    @Test
    fun groupInvitesRequireTrustedContactAndNonContactGroupMembersStayIsolated() {
        // Non-contact cannot invite into a group
        assertEquals(
            InboundGroupDecision.DROP_SILENTLY,
            InboundTrustPolicy.evaluateGroupEnvelope(null, null, false, LxmfGroupCodec.GroupAction.INVITE),
        )
        // Trusted contact can invite
        assertEquals(
            InboundGroupDecision.CREATE_OR_UPDATE_INVITE,
            InboundTrustPolicy.evaluateGroupEnvelope(TrustVerdict.TRUSTED, null, false, LxmfGroupCodec.GroupAction.INVITE),
        )
        // Inside a JOINED group, a non-contact member (trust == null) can send group messages
        assertEquals(
            InboundGroupDecision.ACCEPT_GROUP_MESSAGE,
            InboundTrustPolicy.evaluateGroupEnvelope(
                senderTrust = null,
                existingGroupState = GroupMembershipVerdict.JOINED,
                senderIsMemberOfGroup = true,
                action = LxmfGroupCodec.GroupAction.MESSAGE,
            ),
        )
        // That same non-contact group member's direct messages go quietly to Requests and calls remain blocked when OFF
        val defaults = PrivacySettings()
        assertEquals(InboundMessageDecision.CREATE_REQUEST_INBOX, InboundTrustPolicy.evaluateDirectMessage(null, defaults))
        assertEquals(InboundCallDecision.DROP_SILENTLY, InboundTrustPolicy.evaluateIncomingCall(null, defaults))
    }
}
