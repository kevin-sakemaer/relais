package fr.sakemaer.relais.features.messaging.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConversationListStatusPolicyTest {

    @Test
    fun isVideoCallActiveReflectsAnyVideoFlag() {
        assertFalse(ConversationListStatusPolicy.isVideoCallActive(false, false, false, false))
        assertTrue(ConversationListStatusPolicy.isVideoCallActive(true, false, false, false))
        assertTrue(ConversationListStatusPolicy.isVideoCallActive(false, true, false, false))
        assertTrue(ConversationListStatusPolicy.isVideoCallActive(false, false, true, false))
        assertTrue(ConversationListStatusPolicy.isVideoCallActive(false, false, false, true))
    }

    @Test
    fun resolveActiveCallKindMatchesOnlyOngoingDirectConversation() {
        val peer = "aa".repeat(16)
        val other = "bb".repeat(16)
        val peerId = "cc".repeat(16)

        assertEquals(
            ConversationActiveCallKind.VOICE,
            ConversationListStatusPolicy.resolveActiveCallKind(
                conversationId = peer,
                isGroup = false,
                isSelfNote = false,
                contactIdentityHash = peerId,
                callOngoing = true,
                activeCallDestHash = peer.uppercase(),
                activeCallPeerIdentityHash = "",
                isVideoCall = false,
            ),
        )
        assertEquals(
            ConversationActiveCallKind.VIDEO,
            ConversationListStatusPolicy.resolveActiveCallKind(
                conversationId = peer,
                isGroup = false,
                isSelfNote = false,
                contactIdentityHash = peerId,
                callOngoing = true,
                activeCallDestHash = "",
                activeCallPeerIdentityHash = peerId,
                isVideoCall = true,
            ),
        )
        assertEquals(
            ConversationActiveCallKind.NONE,
            ConversationListStatusPolicy.resolveActiveCallKind(
                conversationId = peer,
                isGroup = false,
                isSelfNote = false,
                contactIdentityHash = peerId,
                callOngoing = false,
                activeCallDestHash = peer,
                activeCallPeerIdentityHash = peerId,
                isVideoCall = true,
            ),
        )
        assertEquals(
            ConversationActiveCallKind.NONE,
            ConversationListStatusPolicy.resolveActiveCallKind(
                conversationId = other,
                isGroup = false,
                isSelfNote = false,
                contactIdentityHash = "",
                callOngoing = true,
                activeCallDestHash = peer,
                activeCallPeerIdentityHash = peerId,
                isVideoCall = false,
            ),
        )
        assertEquals(
            ConversationActiveCallKind.NONE,
            ConversationListStatusPolicy.resolveActiveCallKind(
                conversationId = peer,
                isGroup = true,
                isSelfNote = false,
                contactIdentityHash = peerId,
                callOngoing = true,
                activeCallDestHash = peer,
                activeCallPeerIdentityHash = peerId,
                isVideoCall = false,
            ),
        )
        assertEquals(
            ConversationActiveCallKind.NONE,
            ConversationListStatusPolicy.resolveActiveCallKind(
                conversationId = peer,
                isGroup = false,
                isSelfNote = true,
                contactIdentityHash = peerId,
                callOngoing = true,
                activeCallDestHash = peer,
                activeCallPeerIdentityHash = peerId,
                isVideoCall = true,
            ),
        )
    }

    @Test
    fun shouldShowOutgoingStatusOnlyForReadOutgoingNonSelfMessages() {
        assertTrue(ConversationListStatusPolicy.shouldShowOutgoingStatusInList(true, true, false, 0))
        assertFalse(ConversationListStatusPolicy.shouldShowOutgoingStatusInList(false, true, false, 0))
        assertFalse(ConversationListStatusPolicy.shouldShowOutgoingStatusInList(true, false, false, 0))
        assertFalse(ConversationListStatusPolicy.shouldShowOutgoingStatusInList(true, true, true, 0))
        assertFalse(ConversationListStatusPolicy.shouldShowOutgoingStatusInList(true, true, false, 2))
    }
}
