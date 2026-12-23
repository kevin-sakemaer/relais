package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageLinkParser
import fr.sakemaer.relais.features.messaging.domain.MessageReactionPolicy
import fr.sakemaer.relais.features.messaging.domain.PeerRouteLookupPolicy
import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.GroupTypingCandidate
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedMessagingPoliciesDomainTest {

    @Test
    fun messageAttachmentPolicyAndSniffing() {
        assertTrue(MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.IMAGE, "a.bin", "application/octet-stream"))
        assertFalse(MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.VIDEO, "a.png", "image/png"))
        assertTrue(MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.FILE, "a.bin", "IMAGE/jpeg"))
        assertTrue(MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.FILE, "photo.png", "application/octet-stream"))
        assertFalse(MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.FILE, "doc.pdf", "application/pdf"))

        assertEquals("jpg", MessageAttachmentPolicy.sniffImageFormatExt(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertEquals("png", MessageAttachmentPolicy.sniffImageFormatExt(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, 0, 0, 0)))
        assertEquals("gif", MessageAttachmentPolicy.sniffImageFormatExt("GIF89a...".encodeToByteArray()))
        assertEquals("gif", MessageAttachmentPolicy.sniffImageFormatExt("GIF87a...".encodeToByteArray()))
        assertEquals("webp", MessageAttachmentPolicy.sniffImageFormatExt("RIFF1234WEBP".encodeToByteArray()))
        assertEquals("bmp", MessageAttachmentPolicy.sniffImageFormatExt(byteArrayOf(0x42, 0x4D, 0, 0)))
        assertNull(MessageAttachmentPolicy.sniffImageFormatExt(byteArrayOf(1, 2)))
        // Ensure all MessageContentKind entries are referenced cleanly
        assertEquals(8, MessageContentKind.entries.size)
    }

    @Test
    fun messageLinkParserExtractsAndNormalizesUrls() {
        assertTrue(MessageLinkParser.extractLinks("   ").isEmpty())
        val spans = MessageLinkParser.extractLinks(
            "Check https://example.com/a_(b)), www.relais.sakemaer.fr/docs, http://localhost:8080/hi! and http://badhost",
        )
        assertEquals(3, spans.size)
        assertEquals("https://example.com/a_(b)", spans[0].url)
        assertEquals("https://www.relais.sakemaer.fr/docs", spans[1].url)
        assertEquals("http://localhost:8080/hi", spans[2].url)

        assertNull(MessageLinkParser.normalizeBrowserUrl("ftp://example.com"))
        assertNull(MessageLinkParser.normalizeBrowserUrl("https://.bad.com"))
        assertNull(MessageLinkParser.normalizeBrowserUrl("https://bad.com."))
        assertNull(MessageLinkParser.normalizeBrowserUrl("https://   "))
        assertEquals("http://example.org", MessageLinkParser.normalizeBrowserUrl(" http://example.org "))
    }

    @Test
    fun reactionPolicySelfNoteAndRouteClassifier() {
        assertTrue(MessageReactionPolicy.canAddReactionToMessage(isOutgoing = false))
        assertFalse(MessageReactionPolicy.canAddReactionToMessage(isOutgoing = true))
        assertTrue(MessageReactionPolicy.canToggleReactionPill(isOutgoing = false, currentlyMine = false))
        assertTrue(MessageReactionPolicy.canToggleReactionPill(isOutgoing = true, currentlyMine = true))
        assertFalse(MessageReactionPolicy.canToggleReactionPill(isOutgoing = true, currentlyMine = false))

        assertTrue(SelfNoteConversation.isSelfNote(" Relais_Self_Notes "))
        assertFalse(SelfNoteConversation.isSelfNote(null))
        assertFalse(SelfNoteConversation.isSelfNote("alice"))
        assertEquals(1234L, SelfNoteConversation.initialPeerReadAtMs(SelfNoteConversation.CONVERSATION_ID, false, 1234L))
        assertEquals(0L, SelfNoteConversation.initialPeerReadAtMs(SelfNoteConversation.CONVERSATION_ID, true, 1234L))
        assertEquals(0L, SelfNoteConversation.initialPeerReadAtMs("alice", false, 1234L))

        assertEquals(PeerTransportKind.LOCAL, PeerRouteClassifier.classify("AUTO_LAN", "x"))
        assertEquals(PeerTransportKind.LOCAL, PeerRouteClassifier.classify(null, "auto0"))
        assertEquals(PeerTransportKind.LOCAL, PeerRouteClassifier.classify(null, "lan0"))
        assertEquals(PeerTransportKind.INTERNET, PeerRouteClassifier.classify("TCP_CLIENT", "x"))
        assertEquals(PeerTransportKind.INTERNET, PeerRouteClassifier.classify(null, "tcp_eu"))
        assertEquals(PeerTransportKind.BLE, PeerRouteClassifier.classify("BLE_MESH", "x"))
        assertEquals(PeerTransportKind.BLE, PeerRouteClassifier.classify(null, "ble0"))
        assertEquals(PeerTransportKind.LORA, PeerRouteClassifier.classify("RNODE_USB", "x"))
        assertEquals(PeerTransportKind.LORA, PeerRouteClassifier.classify("RNODE_BT", "x"))
        assertEquals(PeerTransportKind.LORA, PeerRouteClassifier.classify(null, "rnode0"))
        assertEquals(PeerTransportKind.LORA, PeerRouteClassifier.classify(null, "lora0"))
        val route = PeerRouteClassifier.fromRoute("weird", null, 0)
        assertEquals(PeerTransportKind.OTHER, route.transportKind)
        assertEquals(1, route.hops)
    }

    @Test
    fun typingIndicatorPolicyAndNodeMaintenancePolicy() {
        val localRoute = PeerRouteInfo(PeerTransportKind.LOCAL, 1)
        val inetRoute = PeerRouteInfo(PeerTransportKind.INTERNET, 2)
        val loraRoute = PeerRouteInfo(PeerTransportKind.LORA, 1)

        assertTrue(TypingIndicatorPolicy.isTransportEligible(localRoute))
        assertTrue(TypingIndicatorPolicy.isTransportEligible(inetRoute))
        assertFalse(TypingIndicatorPolicy.isTransportEligible(loraRoute))
        assertFalse(TypingIndicatorPolicy.isTransportEligible(null))

        assertTrue(TypingIndicatorPolicy.canSendToDirectPeer(true, false, true, localRoute))
        assertFalse(TypingIndicatorPolicy.canSendToDirectPeer(false, false, true, localRoute))
        assertFalse(TypingIndicatorPolicy.canSendToDirectPeer(true, true, true, localRoute))
        assertFalse(TypingIndicatorPolicy.canSendToDirectPeer(true, false, false, localRoute))
        assertFalse(TypingIndicatorPolicy.canSendToDirectPeer(true, false, true, loraRoute))

        val candidates = listOf(
            GroupTypingCandidate(" Alice ", true, localRoute),
            GroupTypingCandidate("alice", true, inetRoute),
            GroupTypingCandidate("bob", false, localRoute),
            GroupTypingCandidate("carol", true, loraRoute),
        )
        assertEquals(emptyList(), TypingIndicatorPolicy.filterEligibleGroupTargets(false, 2, candidates))
        assertEquals(emptyList(), TypingIndicatorPolicy.filterEligibleGroupTargets(true, 0, candidates))
        assertEquals(emptyList(), TypingIndicatorPolicy.filterEligibleGroupTargets(true, 10, candidates))
        assertEquals(listOf("alice"), TypingIndicatorPolicy.filterEligibleGroupTargets(true, 3, candidates))

        assertTrue(TypingIndicatorPolicy.shouldTransmitActivity(null, TypingKind.TEXT, 100L, 200L))
        assertFalse(TypingIndicatorPolicy.shouldTransmitActivity(null, null, 100L, 200L))
        assertTrue(TypingIndicatorPolicy.shouldTransmitActivity(TypingKind.VOICE, TypingKind.TEXT, 100L, 200L))
        assertFalse(TypingIndicatorPolicy.shouldTransmitActivity(TypingKind.TEXT, TypingKind.TEXT, 100L, 1_000L))
        assertTrue(TypingIndicatorPolicy.shouldTransmitActivity(TypingKind.TEXT, TypingKind.TEXT, 100L, 5_000L))

        assertNull(TypingIndicatorPolicy.summarizeActiveTypers(emptyList(), false) { it })
        val oneState = listOf(PeerTypingState("c1", "bb", TypingKind.VOICE, 999L))
        val dmSummary = TypingIndicatorPolicy.summarizeActiveTypers(oneState, isGroup = false) { it }
        assertNotNull(dmSummary)
        assertEquals(1, dmSummary.activeCount)
        assertNull(dmSummary.primaryName)
        assertTrue(dmSummary.allVoice)

        val g1 = TypingIndicatorPolicy.summarizeActiveTypers(oneState, isGroup = true) { "Bob" }
        assertEquals("Bob", g1?.primaryName)
        val g2 = TypingIndicatorPolicy.summarizeActiveTypers(
            listOf(
                PeerTypingState("g", "bb", TypingKind.TEXT, 999L),
                PeerTypingState("g", "aa", TypingKind.TEXT, 999L),
            ),
            isGroup = true,
        ) { it.uppercase() }
        assertEquals("AA", g2?.primaryName)
        assertEquals("BB", g2?.secondaryName)
        val g3 = TypingIndicatorPolicy.summarizeActiveTypers(
            listOf(
                PeerTypingState("g", "aa", TypingKind.VOICE, 999L),
                PeerTypingState("g", "bb", TypingKind.VOICE, 999L),
                PeerTypingState("g", "cc", TypingKind.TEXT, 999L),
            ),
            isGroup = true,
        ) { it }
        assertEquals(3, g3?.activeCount)
        assertFalse(g3?.allVoice ?: true)

        assertEquals(10_000L, NodeMaintenancePolicy.outboundRetryBackoffMs(0))
        assertEquals(120_000L, NodeMaintenancePolicy.outboundRetryBackoffMs(10))
        assertTrue(NodeMaintenancePolicy.shouldSyncPropagation(1000L, 0L, true))
        assertFalse(NodeMaintenancePolicy.shouldSyncPropagation(20_000L, 1_000L, true))
        assertTrue(NodeMaintenancePolicy.shouldSyncPropagation(130_000L, 1_000L, false))
        assertFalse(NodeMaintenancePolicy.shouldSyncPropagation(60_000L, 1_000L, false))
        assertTrue(NodeMaintenancePolicy.shouldPeriodicReannounce(1000L, 0L))
        assertFalse(NodeMaintenancePolicy.shouldPeriodicReannounce(60_000L, 1_000L))
        assertTrue(NodeMaintenancePolicy.shouldPeriodicReannounce(66 * 60_000L, 1_000L))
        assertTrue(NodeMaintenancePolicy.shouldTriggerReconnectRefresh(1000L, 0L))
        assertFalse(NodeMaintenancePolicy.shouldTriggerReconnectRefresh(2000L, 1000L))
        assertTrue(NodeMaintenancePolicy.shouldTriggerReconnectRefresh(5000L, 1000L))

        val p = "a".repeat(32)
        val b1 = "b".repeat(32)
        val b2 = "c".repeat(32)
        val b3 = "d".repeat(32)
        assertEquals(
            listOf(b2, b1),
            NodeMaintenancePolicy.selectBackupPropagationHexes(
                p,
                listOf("short" to 1, p to 1, b1 to 3, b2 to 2, b2.uppercase() to 2, b3 to 5),
                maxBackups = 2,
            ),
        )
        assertEquals(listOf(b1), NodeMaintenancePolicy.selectBackupPropagationHexes(p, listOf(b1 to 1)))
    }

    @Test
    fun readReceiptDeliveryAndPeerRouteLookupPoliciesCoverAllBranches() {
        assertEquals(7, MessageDeliveryStatus.entries.size)
        val validHashes = (1..6).map { idx -> "$idx".repeat(64) }
        val normalized = ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(
            listOf("  ${validHashes[0].uppercase()} ", validHashes[0], "short", "z".repeat(64)) + validHashes.drop(1),
        )
        assertEquals(validHashes, normalized)
        val chunks = ReadReceiptDeliveryPolicy.chunkForTransmission(validHashes)
        assertEquals(listOf(validHashes.take(5), validHashes.drop(5)), chunks)
        assertEquals("rr:${"aa".repeat(16)}:${validHashes[0]}", ReadReceiptDeliveryPolicy.buildQueueId(" ${"AA".repeat(16)} ", " ${validHashes[0]} "))
        assertTrue(ReadReceiptDeliveryPolicy.isReadReceiptQueueReason(ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT))
        assertFalse(ReadReceiptDeliveryPolicy.isReadReceiptQueueReason("RETRY"))

        val t0 = 1_000_000L
        assertTrue(ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, 1, t0, t0 + 100L))
        assertTrue(ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(LxmfRouter.DeliveryOutcome.FAILED_REJECTED, 1, t0, t0 + 100L))
        assertFalse(ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, 1, t0, t0 + 100L))
        assertFalse(ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_ATTEMPTS, t0, t0 + 100L))
        assertFalse(ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, 1, t0, t0 + ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS + 1L))

        assertTrue(ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(0L, MessageDeliveryStatus.SENT_RELAY))
        assertTrue(ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(1234L, MessageDeliveryStatus.DELIVERED))
        assertFalse(ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(1234L, MessageDeliveryStatus.SENT_RELAY))

        val peer = "aabbccddeeff00112233445566778899"
        assertTrue(PeerRouteLookupPolicy.isValidPeerDestHash("  ${peer.uppercase()}  "))
        assertFalse(PeerRouteLookupPolicy.isValidPeerDestHash("short"))
        assertFalse(PeerRouteLookupPolicy.isValidPeerDestHash("zzzzccddeeff00112233445566778899"))
        assertFalse(PeerRouteLookupPolicy.isValidPeerDestHash("!!!!ccddeeff00112233445566778899"))
        assertFalse(PeerRouteLookupPolicy.isValidPeerDestHash(SelfNoteConversation.CONVERSATION_ID))

        val lan = setOf("auto_lan")
        val lanAndTcp = setOf("auto_lan", "tcp_1")
        assertFalse(PeerRouteLookupPolicy.shouldRequestPathOnOpen(true, peer, false, false, lan, 10_000L, 0L, emptySet()))
        assertFalse(PeerRouteLookupPolicy.shouldRequestPathOnOpen(false, SelfNoteConversation.CONVERSATION_ID, false, false, lan, 10_000L, 0L, emptySet()))
        assertFalse(PeerRouteLookupPolicy.shouldRequestPathOnOpen(false, peer, true, false, lan, 10_000L, 0L, emptySet()))
        assertFalse(PeerRouteLookupPolicy.shouldRequestPathOnOpen(false, peer, false, true, lan, 10_000L, 0L, emptySet()))
        assertFalse(PeerRouteLookupPolicy.shouldRequestPathOnOpen(false, peer, false, false, emptySet(), 10_000L, 0L, emptySet()))
        assertTrue(PeerRouteLookupPolicy.shouldRequestPathOnOpen(false, peer, false, false, lan, 10_000L, 0L, emptySet()))
        assertFalse(PeerRouteLookupPolicy.shouldRequestPathOnOpen(false, peer, false, false, lan, 20_000L, 10_000L, lan))
        assertTrue(PeerRouteLookupPolicy.shouldRequestPathOnOpen(false, peer, false, false, lanAndTcp, 20_000L, 10_000L, lan))
        assertTrue(PeerRouteLookupPolicy.shouldRequestPathOnOpen(false, peer, false, false, lan, 10_000L + PeerRouteLookupPolicy.REQUEST_COOLDOWN_MS, 10_000L, lan))
    }

    @Test
    fun readReceiptCatchUpPiggybackAndDirectConfirmPoliciesCoverAllBranches() {
        val h1 = "11".repeat(32)
        val h2 = "22".repeat(32)
        val h3 = "33".repeat(32)
        val h4 = "44".repeat(32)
        val h5 = "55".repeat(32)
        val h6 = "66".repeat(32)
        val t0 = 10_000_000L

        assertTrue(ReadReceiptDeliveryPolicy.isReadReceiptQueueReason(ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT))
        assertTrue(ReadReceiptDeliveryPolicy.isReadReceiptQueueReason(ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM))
        assertFalse(ReadReceiptDeliveryPolicy.isReadReceiptQueueReason("NO_PATH"))
        assertTrue(ReadReceiptDeliveryPolicy.isDirectConfirmQueueReason(ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM))
        assertFalse(ReadReceiptDeliveryPolicy.isDirectConfirmQueueReason(ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT))

        assertTrue(ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT))
        assertTrue(ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC))
        assertFalse(ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED))
        assertFalse(ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH))
        assertFalse(ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(LxmfRouter.DeliveryOutcome.FAILED_REJECTED))

        assertTrue(ReadReceiptDeliveryPolicy.shouldEnqueueDirectConfirmAfterPropagation(LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED, 1, t0, t0 + 1_000L))
        assertFalse(ReadReceiptDeliveryPolicy.shouldEnqueueDirectConfirmAfterPropagation(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, 1, t0, t0 + 1_000L))
        assertFalse(ReadReceiptDeliveryPolicy.shouldEnqueueDirectConfirmAfterPropagation(LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED, ReadReceiptDeliveryPolicy.MAX_DIRECT_CONFIRM_ATTEMPTS, t0, t0 + 1_000L))
        assertFalse(ReadReceiptDeliveryPolicy.shouldEnqueueDirectConfirmAfterPropagation(LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED, 1, t0, t0 + ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS + 1L))

        assertFalse(ReadReceiptDeliveryPolicy.shouldRetryDirectConfirm(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, 1, t0, t0 + 1_000L))
        assertFalse(ReadReceiptDeliveryPolicy.shouldRetryDirectConfirm(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, 1, t0, t0 + 1_000L))
        assertTrue(ReadReceiptDeliveryPolicy.shouldRetryDirectConfirm(LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED, 1, t0, t0 + 1_000L))
        assertTrue(ReadReceiptDeliveryPolicy.shouldRetryDirectConfirm(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, 1, t0, t0 + 1_000L))
        assertFalse(ReadReceiptDeliveryPolicy.shouldRetryDirectConfirm(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, ReadReceiptDeliveryPolicy.MAX_DIRECT_CONFIRM_ATTEMPTS, t0, t0 + 1_000L))
        assertFalse(ReadReceiptDeliveryPolicy.shouldRetryDirectConfirm(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, 1, t0, t0 + ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS + 1L))

        assertEquals(emptyList(), ReadReceiptDeliveryPolicy.buildReceiptTargetsWithCatchUp(emptyList(), listOf(h1)))
        assertEquals(listOf(h1, h2, h3, h4, h5), ReadReceiptDeliveryPolicy.buildReceiptTargetsWithCatchUp(listOf(h1, h2, h3, h4, h5), listOf(h6)))
        assertEquals(listOf(h6, h1, h2, h3, h4), ReadReceiptDeliveryPolicy.buildReceiptTargetsWithCatchUp(listOf(h6), listOf(h6, "bad", h1, h2, h3, h4, h5)))

        assertEquals(emptyList(), ReadReceiptDeliveryPolicy.selectPiggybackHashes(120, false, emptyList()))
        assertEquals(listOf(h1, h2, h3, h4, h5), ReadReceiptDeliveryPolicy.selectPiggybackHashes(120, true, listOf(h1, h2, h3, h4, h5, h6)))
        assertEquals(listOf(h1, h2, h3, h4, h5), ReadReceiptDeliveryPolicy.selectPiggybackHashes(320, false, listOf(h1, h2, h3, h4, h5, h6)))
        assertEquals(listOf(h1, h2, h3, h4), ReadReceiptDeliveryPolicy.selectPiggybackHashes(118, false, listOf(h1, h2, h3, h4, h5)))
        assertEquals(emptyList(), ReadReceiptDeliveryPolicy.selectPiggybackHashes(265, false, listOf(h1, h2)))

        assertEquals(emptyList(), ReadReceiptDeliveryPolicy.extractImplicitReadTargets(true, h1, h2))
        assertEquals(listOf(h1), ReadReceiptDeliveryPolicy.extractImplicitReadTargets(false, h1, null))
        assertEquals(listOf(h2), ReadReceiptDeliveryPolicy.extractImplicitReadTargets(false, null, h2))
        assertEquals(listOf(h1, h2), ReadReceiptDeliveryPolicy.extractImplicitReadTargets(false, h1, h2))
        assertEquals(listOf(h1), ReadReceiptDeliveryPolicy.extractImplicitReadTargets(false, h1, h1))
        assertEquals(emptyList(), ReadReceiptDeliveryPolicy.extractImplicitReadTargets(false, "bad", null))
    }
}
