package fr.sakemaer.relais.features.privacy.domain.policy

import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.InboundCallDecision
import fr.sakemaer.relais.features.privacy.domain.model.InboundGroupDecision
import fr.sakemaer.relais.features.privacy.domain.model.InboundMessageDecision
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict

/**
 * Pure Kotlin inbound trust firewall for DMs, LXST calls, and group envelopes.
 *
 * Guarantees:
 * - Unknown DMs and calls are silently dropped by default (when toggles are OFF).
 * - Blocked senders are ALWAYS silently dropped regardless of toggles.
 * - Only TRUSTED contacts can trigger a visible group invite; non-contact group members
 *   inside a JOINED group are visible inside that group only, never gaining DM/call access.
 */
object InboundTrustPolicy {

    fun evaluateDirectMessage(
        senderTrust: TrustVerdict?,
        settings: PrivacySettings,
    ): InboundMessageDecision = when (senderTrust) {
        TrustVerdict.TRUSTED -> InboundMessageDecision.ACCEPT_INBOX
        TrustVerdict.BLOCKED -> InboundMessageDecision.DROP_SILENTLY
        TrustVerdict.REQUEST_PENDING ->
            if (settings.allowUnknownMessages) {
                InboundMessageDecision.ACCEPT_UNKNOWN_INBOX
            } else {
                InboundMessageDecision.ACCEPT_REQUEST_INBOX
            }
        null ->
            if (settings.allowUnknownMessages) {
                InboundMessageDecision.ACCEPT_UNKNOWN_INBOX
            } else {
                InboundMessageDecision.CREATE_REQUEST_INBOX
            }
    }

    fun evaluateIncomingCall(
        callerTrust: TrustVerdict?,
        settings: PrivacySettings,
    ): InboundCallDecision = when (callerTrust) {
        TrustVerdict.TRUSTED -> InboundCallDecision.RING_CONTACT
        TrustVerdict.BLOCKED -> InboundCallDecision.DROP_SILENTLY
        TrustVerdict.REQUEST_PENDING,
        null ->
            if (settings.allowUnknownCalls) {
                InboundCallDecision.RING_UNKNOWN
            } else {
                InboundCallDecision.DROP_SILENTLY
            }
    }

    fun evaluateGroupEnvelope(
        senderTrust: TrustVerdict?,
        existingGroupState: GroupMembershipVerdict?,
        senderIsMemberOfGroup: Boolean,
        action: LxmfGroupCodec.GroupAction,
    ): InboundGroupDecision {
        if (senderTrust == TrustVerdict.BLOCKED) return InboundGroupDecision.DROP_SILENTLY
        return when (action) {
            LxmfGroupCodec.GroupAction.INVITE -> {
                if (senderTrust == TrustVerdict.TRUSTED && existingGroupState != GroupMembershipVerdict.LEFT) {
                    InboundGroupDecision.CREATE_OR_UPDATE_INVITE
                } else {
                    InboundGroupDecision.DROP_SILENTLY
                }
            }
            LxmfGroupCodec.GroupAction.MESSAGE,
            LxmfGroupCodec.GroupAction.RENAME,
            LxmfGroupCodec.GroupAction.MEMBER_ADD,
            LxmfGroupCodec.GroupAction.MEMBER_LEAVE -> {
                if (existingGroupState == GroupMembershipVerdict.JOINED && senderIsMemberOfGroup) {
                    InboundGroupDecision.ACCEPT_GROUP_MESSAGE
                } else {
                    InboundGroupDecision.DROP_SILENTLY
                }
            }
        }
    }
}
