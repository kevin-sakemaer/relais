package fr.sakemaer.relais.features.privacy

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySample
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.features.privacy.domain.policy.CallNotificationAction
import fr.sakemaer.relais.features.privacy.domain.policy.NotificationVisibilityPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationVisibilityPolicyTest {

    @Test
    fun enforcesDesktopMaxAgeAndForegroundVisibilityRules() {
        val now = 2_000_000_000L
        val maxAge = NotificationVisibilityPolicy.DEFAULT_DESKTOP_MAX_AGE_MS

        assertTrue(
            NotificationVisibilityPolicy.shouldShowMessageNotification(
                appInForeground = false,
                isConversationMuted = false,
                messageTimestampMs = now - maxAge + 1_000L,
                nowMs = now,
                maxAgeMs = maxAge,
            ),
        )
        assertTrue(
            NotificationVisibilityPolicy.shouldShowMessageNotification(
                appInForeground = false,
                isConversationMuted = false,
                messageTimestampMs = now - maxAge,
                nowMs = now,
                maxAgeMs = maxAge,
            ),
        )
        assertFalse(
            NotificationVisibilityPolicy.shouldShowMessageNotification(
                appInForeground = false,
                isConversationMuted = false,
                messageTimestampMs = now - maxAge - 1L,
                nowMs = now,
                maxAgeMs = maxAge,
            ),
        )
        assertFalse(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = false, isConversationMuted = true))
        assertTrue(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = false, messageTimestampMs = 0L, nowMs = now, maxAgeMs = maxAge))
        assertTrue(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = false, messageTimestampMs = now, nowMs = 0L, maxAgeMs = maxAge))
        assertTrue(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = true))
        assertTrue(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = true, activeConversationId = "alice", incomingConversationId = null))
        assertTrue(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = true, activeConversationId = "", incomingConversationId = "alice"))
        assertTrue(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = true, activeConversationId = "alice", incomingConversationId = ""))
        assertFalse(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = true, activeConversationId = "alice", incomingConversationId = "ALICE"))
        assertTrue(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = true, activeConversationId = "alice", incomingConversationId = "bob"))

        assertTrue(NotificationVisibilityPolicy.shouldShowIncomingCallNotification(appInForeground = false))
        assertFalse(NotificationVisibilityPolicy.shouldShowIncomingCallNotification(appInForeground = true))
        assertTrue(NotificationVisibilityPolicy.shouldShowOngoingCallNotification(appInForeground = false, callActive = true))
        assertTrue(NotificationVisibilityPolicy.shouldShowOngoingCallNotification(appInForeground = true, callActive = true))
        assertFalse(NotificationVisibilityPolicy.shouldShowOngoingCallNotification(appInForeground = false, callActive = false))

        assertEquals(CallNotificationAction.SHOW_ONGOING, NotificationVisibilityPolicy.callNotificationActionForForegroundChange(appInForeground = true, isIncomingRinging = true, isCallActive = true))
        assertEquals(CallNotificationAction.CANCEL, NotificationVisibilityPolicy.callNotificationActionForForegroundChange(appInForeground = true, isIncomingRinging = true, isCallActive = false))
        assertEquals(CallNotificationAction.SHOW_INCOMING, NotificationVisibilityPolicy.callNotificationActionForForegroundChange(appInForeground = false, isIncomingRinging = true, isCallActive = false))
        assertEquals(CallNotificationAction.SHOW_ONGOING, NotificationVisibilityPolicy.callNotificationActionForForegroundChange(appInForeground = false, isIncomingRinging = false, isCallActive = true))
        assertEquals(CallNotificationAction.CANCEL, NotificationVisibilityPolicy.callNotificationActionForForegroundChange(appInForeground = false, isIncomingRinging = false, isCallActive = false))
    }

    @Test
    fun inboundStoragePortDefaultsPreserveDuplicateAndOptionalHooks() {
        var storedCount = 0
        var known = false
        val port = object : InboundStoragePort {
            override fun getPrivacySettings() = PrivacySettings()
            override fun getContactTrust(destHash: String) = TrustVerdict.TRUSTED to "Alice"
            override fun createPendingRequestContact(destHash: String, displayName: String) {}
            override fun getGroupState(groupIdHex: String, senderDestHash: String) = GroupMembershipVerdict.JOINED to true
            override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) {}
            override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
            override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {}
            override fun hasStoredMessage(messageHash: String): Boolean = known
            override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
            override fun getGroupDisplayName(groupIdHex: String): String? = null
            override fun storeInboundMessage(msg: InboundMessageToPersist) { storedCount++; known = true }
        }
        port.removeInboundReaction("t", "c", "s", "👍")
        port.storeInboundTelemetrySample(InboundTelemetrySample("s1", "a", "{}", 1L))
        port.markPeerSupportsReadReceipts("a")
        port.markPeerCapabilities("a", 1)
        port.markPeerCapabilities("a", 0)
        port.recordInboundReadReceipt("a", listOf("h1"), 10L)
        port.recordInboundTyping("c", "a", TypingKind.TEXT, 1_000L)
        port.clearInboundTyping("c", "a")
        assertNull(port.getGroupDisplayName("g1"))
        assertTrue(port.upsertGroupInviteIfNew("g1", "Group", "a", emptyList()))
        assertTrue(port.storeInboundReactionIfNew("t", "c", "a", "👍", 10L))
        val msg = InboundMessageToPersist("h1", "a", false, "a", "Alice", "hi", "TEXT", null, "", "", "", 10L)
        assertTrue(port.storeInboundMessageIfNew(msg))
        assertFalse(port.storeInboundMessageIfNew(msg))
        assertEquals(1, storedCount)
    }

    @Test
    fun processInboundSuppressesNotificationsForDuplicateInviteAndLocationPin() {
        val dupStorage = object : InboundStoragePort {
            override fun getPrivacySettings() = PrivacySettings()
            override fun getContactTrust(destHash: String) = TrustVerdict.TRUSTED to "Alice"
            override fun createPendingRequestContact(destHash: String, displayName: String) {}
            override fun getGroupState(groupIdHex: String, senderDestHash: String) = GroupMembershipVerdict.JOINED to true
            override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) {}
            override fun upsertGroupInviteIfNew(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) = false
            override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
            override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {}
            override fun storeInboundMessageIfNew(msg: InboundMessageToPersist) = false
            override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
            override fun getGroupDisplayName(groupIdHex: String): String? = null
            override fun storeInboundMessage(msg: InboundMessageToPersist) {}
        }
        val clock = object : WallClock { override fun currentTimeMillis(): Long = 1_700_000_000_000L }
        val useCase = ProcessInboundLxmfUseCase(dupStorage, clock)
        val src = ByteArray(16) { 0xAA.toByte() }
        val dst = ByteArray(16) { 0xBB.toByte() }
        val gid = "cc".repeat(16)

        val inviteMsg = LxmfMessage(
            destinationHash = dst,
            sourceHash = src,
            timestampSeconds = 1_700_000_000.0,
            title = "",
            content = "",
            fields = LxmfGroupCodec.encodeFields(
                LxmfGroupCodec.GroupEnvelope(gid, LxmfGroupCodec.GroupAction.INVITE, "Mesh", listOf(LxmfGroupCodec.GroupMemberDescriptor("aa".repeat(16), "Alice"))),
            ),
            messageHash = ByteArray(32) { 1 },
            signatureValid = true,
        )
        assertNull(useCase.execute(inviteMsg))

        val locFields = linkedMapOf<Int, Any?>(
            LxmfConstants.FIELD_TELEMETRY to LxmfTelemetryCodec.encodeTelemetryField(
                LxmfTelemetryCodec.LocationTelemetry(48.8566, 2.3522, 35.0, 0.0, 0.0, 5.0, 1_700_000_000L),
            ),
            LxmfConstants.FIELD_LOCATION_PIN to 1,
        )
        val locMsg = LxmfMessage(
            destinationHash = dst,
            sourceHash = src,
            timestampSeconds = 1_700_000_001.0,
            title = "",
            content = "Pin",
            fields = locFields,
            messageHash = ByteArray(32) { 2 },
            signatureValid = true,
        )
        assertNull(useCase.execute(locMsg))
    }
}
