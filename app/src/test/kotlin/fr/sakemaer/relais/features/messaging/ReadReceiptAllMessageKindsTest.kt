package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.features.messaging.domain.MessageStatusDisplayPolicy
import fr.sakemaer.relais.features.messaging.domain.OutgoingStatusIndicator
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySample
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReadReceiptAllMessageKindsTest {

    private class FakeAllKindsStorage : InboundStoragePort {
        val contacts = HashMap<String, Pair<TrustVerdict?, String?>>()
        val readCapablePeers = HashSet<String>()
        val persistedMessages = ArrayList<InboundMessageToPersist>()
        val recordedReceipts = ArrayList<Triple<String, List<String>, Long>>()
        val telemetrySamples = ArrayList<InboundTelemetrySample>()
        var groupState: Pair<GroupMembershipVerdict?, Boolean> = GroupMembershipVerdict.JOINED to true

        override fun getPrivacySettings() = PrivacySettings(allowUnknownMessages = true)
        override fun getContactTrust(destHash: String) = contacts[destHash.lowercase()] ?: (null to null)
        override fun createPendingRequestContact(destHash: String, displayName: String) {}
        override fun getGroupState(groupIdHex: String, senderDestHash: String) = groupState
        override fun upsertGroupInvite(
            groupIdHex: String,
            groupName: String,
            invitedByHash: String,
            members: List<LxmfGroupCodec.GroupMemberDescriptor>,
        ) {}
        override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
        override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {}
        override fun storeInboundMessage(msg: InboundMessageToPersist) { persistedMessages += msg }
        override fun storeInboundTelemetrySample(sample: InboundTelemetrySample) { telemetrySamples += sample }
        override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
        override fun getGroupDisplayName(groupIdHex: String) = "Family"
        override fun markPeerSupportsReadReceipts(destHash: String) { readCapablePeers += destHash.lowercase() }
        override fun recordInboundReadReceipt(senderDestHash: String, targetMessageHashes: List<String>, readAtMs: Long) {
            recordedReceipts += Triple(senderDestHash.lowercase(), targetMessageHashes, readAtMs)
        }
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    private fun destBytes(id: RnsIdentity) =
        RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

    @Test
    fun allSevenMessageKindsRoundTripCanonicalHashAndReadReceiptWithAndWithoutStamp() {
        val sender = RnsIdentity.generate()
        val recipient = RnsIdentity.generate()
        val senderDest = destBytes(sender)
        val recipientDest = destBytes(recipient)
        val senderHex = RelaisCryptoPrimitives.toHexLower(senderDest)

        val thirdCardId = RnsIdentity.generate()
        val thirdCardHex = RelaisCryptoPrimitives.toHexLower(destBytes(thirdCardId))
        val thirdCardPk = RelaisCryptoPrimitives.toHexLower(thirdCardId.publicKey)

        val storage = FakeAllKindsStorage().apply {
            contacts[senderHex] = TrustVerdict.TRUSTED to "Peer"
        }
        val clock = object : WallClock {
            override fun currentTimeMillis(): Long = 1_734_000_000_000L
        }
        val useCase = ProcessInboundLxmfUseCase(storage, clock)

        val jpegStub = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        val oggStub = "OggS\u0000\u0002".toByteArray(Charsets.UTF_8) + ByteArray(24)
        val mp4Stub = ByteArray(16).also { "ftypisom".toByteArray().copyInto(it, 4) }
        val pdfStub = "%PDF-1.7\n".toByteArray(Charsets.UTF_8)

        data class KindSpec(
            val expectedKind: String,
            val content: String,
            val extraFields: Map<Int, Any?>,
        )

        val specs = listOf(
            KindSpec("TEXT", "Hello world", emptyMap()),
            KindSpec("IMAGE", "", LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("jpg", jpegStub))),
            KindSpec("FILE", "", LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment("doc.pdf", pdfStub)))),
            KindSpec("AUDIO", "", LxmfAttachmentsCodec.encodeFields(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, oggStub))),
            KindSpec("VIDEO", "", LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment("clip.mp4", mp4Stub)))),
            KindSpec(
                "LOCATION",
                "",
                mapOf(
                    LxmfConstants.FIELD_TELEMETRY to LxmfTelemetryCodec.encodeTelemetryField(
                        LxmfTelemetryCodec.LocationTelemetry(45.6047, 5.4442, 150.0, 0.0, 0.0, 8.0, 1_734_000_000L),
                    ),
                    LxmfConstants.FIELD_LOCATION_PIN to 1,
                ),
            ),
            KindSpec(
                "CONTACT_CARD",
                "Alice card",
                LxmfContactCardCodec.encodeFields(
                    LxmfContactCardCodec.ContactCardPayload(
                        destHashHex = thirdCardHex,
                        displayName = "Alice",
                        publicKeyHex = thirdCardPk,
                        introNote = "Ping me",
                    ),
                ),
            ),
        )

        val senderBackStorage = FakeAllKindsStorage().apply {
            val recipientHex = RelaisCryptoPrimitives.toHexLower(recipientDest)
            contacts[recipientHex] = TrustVerdict.TRUSTED to "Recipient"
        }
        val senderUseCase = ProcessInboundLxmfUseCase(senderBackStorage, clock)

        for (withStamp in listOf(false, true)) {
            storage.persistedMessages.clear()
            storage.readCapablePeers.clear()
            senderBackStorage.recordedReceipts.clear()

            val expectedHashes = ArrayList<String>(specs.size)
            specs.forEachIndexed { idx, spec ->
                val fields = LinkedHashMap<Int, Any?>()
                fields.putAll(LxmfReadReceiptCodec.encodeCapabilityFields())
                fields.putAll(spec.extraFields)

                val packed = LxmfCodec.packDirect(
                    LxmfMessage(
                        destinationHash = recipientDest,
                        sourceHash = senderDest,
                        timestampSeconds = 1_734_000_000.0 + idx + (if (withStamp) 100 else 0),
                        title = "",
                        content = spec.content,
                        fields = fields,
                        stamp = if (withStamp) ByteArray(RnsConstants.LXMF_STAMP_LENGTH) { (idx + 1).toByte() } else null,
                    ),
                    sender,
                )
                val packedHashHex = RelaisCryptoPrimitives.toHexLower(packed.messageHash)
                val unpacked = LxmfCodec.unpackDirect(packed.fullBytes) { sender }
                assertNotNull("unpackDirect failed for ${spec.expectedKind} (stamp=$withStamp)", unpacked)
                assertTrue("signature invalid for ${spec.expectedKind}", unpacked!!.signatureValid)
                assertEquals("hash mismatch for ${spec.expectedKind}", packedHashHex, unpacked.messageHashHex)
                assertEquals(64, unpacked.messageHashHex.length)

                val notif = useCase.execute(unpacked)
                assertNotNull("notif null for ${spec.expectedKind}", notif)
                val persisted = storage.persistedMessages.last()
                assertEquals(spec.expectedKind, persisted.kind)
                assertEquals(unpacked.messageHashHex, persisted.messageHash)
                assertTrue(senderHex in storage.readCapablePeers)
                expectedHashes += unpacked.messageHashHex
            }

            // Now encode read receipt in opportunistic-safe batches of 5 and send back to original sender
            val batches = ReadReceiptDeliveryPolicy.chunkForTransmission(expectedHashes)
            assertEquals(2, batches.size)
            assertEquals(5, batches[0].size)
            assertEquals(2, batches[1].size)

            val receivedHashesBack = ArrayList<String>()
            val bubbleCountBefore = senderBackStorage.persistedMessages.size
            for (batch in batches) {
                val receiptFields = LxmfReadReceiptCodec.encodeReadReceiptFields(batch, 1_734_000_999_000L)
                val receiptPacked = LxmfCodec.packDirect(
                    LxmfMessage(
                        destinationHash = senderDest,
                        sourceHash = recipientDest,
                        timestampSeconds = 1_734_000_999.0,
                        title = "",
                        content = "",
                        fields = receiptFields,
                    ),
                    recipient,
                )
                val receiptUnpacked = LxmfCodec.unpackDirect(receiptPacked.fullBytes) { recipient }!!
                assertTrue(receiptUnpacked.signatureValid)
                val receiptNotif = senderUseCase.execute(receiptUnpacked)
                assertNull("Pure read receipt must stay silent", receiptNotif)
                receivedHashesBack += senderBackStorage.recordedReceipts.last().second
            }
            assertEquals(bubbleCountBefore, senderBackStorage.persistedMessages.size)
            assertEquals(expectedHashes, receivedHashesBack)
        }
    }

    @Test
    fun readReceiptDeliveryPolicyCoversBatchSizeRetryAndMonotonicTransitions() {
        val h1 = "aa".repeat(32)
        val h2 = "bb".repeat(32)
        val h3 = "cc".repeat(32)
        val h4 = "dd".repeat(32)
        val h5 = "ee".repeat(32)
        val h6 = "ff".repeat(32)

        val normalized = ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(
            listOf(" ${h1.uppercase()} ", h1, "bad-hash", "zz".repeat(32), h2),
        )
        assertEquals(listOf(h1, h2), normalized)
        assertTrue(ReadReceiptDeliveryPolicy.chunkForTransmission(emptyList()).isEmpty())

        val chunks = ReadReceiptDeliveryPolicy.chunkForTransmission(listOf(h1, h2, h3, h4, h5, h6))
        assertEquals(2, chunks.size)
        assertEquals(5, chunks[0].size)
        assertEquals(1, chunks[1].size)

        // Verify a 5-hash read-receipt packet fits inside the 300B opportunistic ceiling
        val me = RnsIdentity.generate()
        val peer = RnsIdentity.generate()
        val packed = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = destBytes(peer),
                sourceHash = destBytes(me),
                timestampSeconds = 1_734_000_000.0,
                title = "",
                content = "",
                fields = LxmfReadReceiptCodec.encodeReadReceiptFields(chunks[0], 1_734_000_000_000L),
            ),
            me,
        )
        assertTrue(
            "5-hash read receipt opportunisticSize=${packed.opportunisticSize}B must be <= 300B",
            packed.opportunisticSize <= 300,
        )

        assertEquals("rr:${h1}:${h2}", ReadReceiptDeliveryPolicy.buildQueueId(" ${h1.uppercase()} ", " ${h2.uppercase()} "))
        assertTrue(ReadReceiptDeliveryPolicy.isReadReceiptQueueReason(ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT))
        assertFalse(ReadReceiptDeliveryPolicy.isReadReceiptQueueReason("NO_PATH"))

        val created = 1_000_000L
        assertTrue(
            ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(
                LxmfRouter.DeliveryOutcome.FAILED_NO_PATH,
                attempts = 1,
                createdAtMs = created,
                nowMs = created + 10_000L,
            ),
        )
        assertTrue(
            ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(
                LxmfRouter.DeliveryOutcome.FAILED_REJECTED,
                attempts = ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_ATTEMPTS - 1,
                createdAtMs = created,
                nowMs = created + ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS,
            ),
        )
        assertFalse(
            ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(
                LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT,
                attempts = 1,
                createdAtMs = created,
                nowMs = created + 1_000L,
            ),
        )
        assertFalse(
            ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(
                LxmfRouter.DeliveryOutcome.FAILED_NO_PATH,
                attempts = ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_ATTEMPTS,
                createdAtMs = created,
                nowMs = created + 1_000L,
            ),
        )
        assertFalse(
            ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(
                LxmfRouter.DeliveryOutcome.FAILED_NO_PATH,
                attempts = 1,
                createdAtMs = created,
                nowMs = created + ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS + 1L,
            ),
        )

        // Delivery-state monotonicity after peer read
        assertTrue(ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(0L, MessageDeliveryStatus.SENDING))
        assertTrue(ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(0L, MessageDeliveryStatus.FAILED))
        assertTrue(ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(1_734_000_000_000L, MessageDeliveryStatus.DELIVERED))
        assertFalse(ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(1_734_000_000_000L, MessageDeliveryStatus.SENDING))
        assertFalse(ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(1_734_000_000_000L, MessageDeliveryStatus.QUEUED_WAITING_ONLINE))
        assertFalse(ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(1_734_000_000_000L, MessageDeliveryStatus.SENT_RELAY))
        assertFalse(ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(1_734_000_000_000L, MessageDeliveryStatus.FAILED))
    }

    @Test
    fun trustedGroupSenderCapabilityIsRecordedWithoutBlockingGroupTraffic() {
        val me = RnsIdentity.generate()
        val capableMember = RnsIdentity.generate()
        val plainMember = RnsIdentity.generate()
        val meDest = destBytes(me)
        val capableDest = destBytes(capableMember)
        val plainDest = destBytes(plainMember)
        val capableHex = RelaisCryptoPrimitives.toHexLower(capableDest)
        val plainHex = RelaisCryptoPrimitives.toHexLower(plainDest)

        val storage = FakeAllKindsStorage().apply {
            contacts[capableHex] = TrustVerdict.TRUSTED to "Capable"
            contacts[plainHex] = TrustVerdict.TRUSTED to "Plain"
        }
        val clock = object : WallClock {
            override fun currentTimeMillis(): Long = 1_734_100_000_000L
        }
        val useCase = ProcessInboundLxmfUseCase(storage, clock)
        val groupEnv = LxmfGroupCodec.GroupEnvelope(
            groupIdHex = "12".repeat(16),
            action = LxmfGroupCodec.GroupAction.MESSAGE,
            groupName = "Family",
            members = listOf(
                LxmfGroupCodec.GroupMemberDescriptor(capableHex, "Capable"),
                LxmfGroupCodec.GroupMemberDescriptor(plainHex, "Plain"),
            ),
        )

        val fieldsCapable = LinkedHashMap<Int, Any?>()
        fieldsCapable.putAll(LxmfGroupCodec.encodeFields(groupEnv))
        fieldsCapable.putAll(LxmfReadReceiptCodec.encodeCapabilityFields())
        useCase.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = capableDest,
                timestampSeconds = 1_734_100_000.0,
                title = "",
                content = "Group hello",
                fields = fieldsCapable,
            ),
        )
        assertTrue(capableHex in storage.readCapablePeers)

        useCase.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = plainDest,
                timestampSeconds = 1_734_100_001.0,
                title = "",
                content = "Sideband group hello",
                fields = LxmfGroupCodec.encodeFields(groupEnv),
            ),
        )
        assertFalse(plainHex in storage.readCapablePeers)
    }

    @Test
    fun structuralAntiRegressionGuardsEliminateUiRaceAndProtectQueue() {
        val repoRoot = findRepoRoot()
        val mainSrc = File(repoRoot, "app/src/main/kotlin/fr/sakemaer/relais")

        val repoSrc = File(mainSrc, "data/repository/RelaisMessagingQueryRepository.kt").readText()
        val hostSrc = File(mainSrc, "ui/RelaisConversationHost.kt").readText()
        val daoSrc = File(mainSrc, "data/db/MessagesAndQueueDao.kt").readText()
        val gwSrc = File(mainSrc, "service/RelaisOutboundGateway.kt").readText()
        val dispSrc = File(mainSrc, "service/RelaisOutboundDispatcher.kt").readText()

        assertTrue(
            "RelaisMessagingQueryRepository.markConversationRead must check contactsDao directly",
            repoSrc.contains("contactsDao.getContact(conversationId)?.supportsReadReceipts"),
        )
        assertTrue(
            "RelaisConversationHost must call markConversationRead without UI boolean",
            hostSrc.contains("viewModel.markConversationRead(conversationId, isGroup, isSelfNote)"),
        )
        assertTrue(
            "MessagesAndQueueDao.updateDeliveryState must use ReadReceiptDeliveryPolicy",
            daoSrc.contains("ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition"),
        )
        assertTrue(
            "MessagesAndQueueDao.markOutgoingMessagesReadByPeer must clear pending retries",
            daoSrc.contains("pending_outbound_queue") && daoSrc.contains("ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT"),
        )
        assertTrue(
            "RelaisOutboundGateway.sendReadReceipt must enqueue pending receipts if node not ready",
            gwSrc.contains("RelaisReadReceiptDispatcher.enqueuePendingReadReceipts"),
        )
        assertTrue(
            "RelaisOutboundDispatcher.flushQueue must flush pending read receipts",
            dispSrc.contains("RelaisReadReceiptDispatcher.flushPendingReadReceipts"),
        )
    }

    @Test
    fun messageStatusDisplayPolicyDistinguishesAllOutgoingStatesIncludingRead() {
        assertEquals(
            OutgoingStatusIndicator.SENDING,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(MessageDeliveryStatus.SENDING, 0L),
        )
        assertEquals(
            OutgoingStatusIndicator.QUEUED_WAITING_ONLINE,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(MessageDeliveryStatus.QUEUED_WAITING_ONLINE, 0L),
        )
        assertEquals(
            OutgoingStatusIndicator.SENT,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(MessageDeliveryStatus.SENT_DIRECT, 0L),
        )
        assertEquals(
            OutgoingStatusIndicator.SENT,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(MessageDeliveryStatus.SENT_RELAY, 0L),
        )
        assertEquals(
            OutgoingStatusIndicator.DELIVERED,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(MessageDeliveryStatus.DELIVERED, 0L),
        )
        assertEquals(
            OutgoingStatusIndicator.DELIVERED,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(MessageDeliveryStatus.RECEIVED, 0L),
        )
        assertEquals(
            OutgoingStatusIndicator.FAILED,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(MessageDeliveryStatus.FAILED, 0L),
        )
        assertEquals(
            OutgoingStatusIndicator.READ,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(MessageDeliveryStatus.DELIVERED, 1_734_000_000_000L),
        )
        assertEquals(
            OutgoingStatusIndicator.READ,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(MessageDeliveryStatus.SENT_RELAY, 1_734_000_000_000L),
        )
        assertEquals(
            OutgoingStatusIndicator.READ,
            MessageStatusDisplayPolicy.resolveOutgoingIndicator(MessageDeliveryStatus.FAILED, 1_734_000_000_000L),
        )

        val repoRoot = findRepoRoot()
        val mainSrc = File(repoRoot, "app/src/main/kotlin/fr/sakemaer/relais")
        val sharedConvComponentsSrc = File(
            repoRoot,
            "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/components/SharedConversationComponents.kt",
        ).readText()
        val bubbleSrc = File(mainSrc, "features/messaging/presentation/MessageBubble.kt").readText()
        val infoSrc = File(mainSrc, "features/messaging/presentation/MessageInfoDialog.kt").readText()

        assertTrue(bubbleSrc.contains("MessageStatusDisplayPolicy.resolveOutgoingIndicator("))
        assertTrue(bubbleSrc.contains("OutgoingStatusIndicator.READ"))
        assertTrue(bubbleSrc.contains("SharedOutgoingStatusIcon("))
        assertTrue(sharedConvComponentsSrc.contains("CircleShape"))
        assertTrue(sharedConvComponentsSrc.contains("MaterialTheme.colorScheme.primary"))
        assertTrue(sharedConvComponentsSrc.contains("MaterialTheme.colorScheme.onPrimary"))
        assertTrue(sharedConvComponentsSrc.contains("SharedOutgoingTick.READ"))
        assertTrue(infoSrc.contains("message.outgoing && message.peerReadAtMs > 0L"))
    }
}
