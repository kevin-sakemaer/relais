package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LxmfInteractionCodecTest {

    private val validTargetHex = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"

    @Test
    fun canonicalReplyRoundTripsThroughLxmfCodec() {
        val sender = RnsIdentity.generate()
        val recipient = RnsIdentity.generate()
        val sourceHash = RnsDestination.destinationHash(sender, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val destHash = RnsDestination.destinationHash(recipient, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val fields = LxmfInteractionCodec.encodeReplyFields(
            replyToHashHex = validTargetHex.uppercase(),
            replyQuote = "  Meet at checkpoint Bravo at 18:00  ",
        )
        val packed = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = destHash,
                sourceHash = sourceHash,
                timestampSeconds = 1_700_000_000.0,
                title = "",
                content = "Copy, on my way.",
                fields = fields,
            ),
            sender,
        )
        val unpacked = LxmfCodec.unpackDirect(packed.fullBytes) { sender }
        assertNotNull(unpacked)
        assertTrue(unpacked.signatureValid)

        val decoded = LxmfInteractionCodec.decodeReply(unpacked.fields)
        assertNotNull(decoded)
        assertEquals(validTargetHex, decoded.replyToHashHex)
        assertEquals("Meet at checkpoint Bravo at 18:00", decoded.replyQuote)
    }

    @Test
    fun canonicalReactionRoundTripsThroughLxmfCodecWithMultiCodepointEmoji() {
        val sender = RnsIdentity.generate()
        val recipient = RnsIdentity.generate()
        val sourceHash = RnsDestination.destinationHash(sender, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val destHash = RnsDestination.destinationHash(recipient, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val emoji = "❤️"
        val fields = LxmfInteractionCodec.encodeReactionFields(validTargetHex, emoji)
        val packed = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = destHash,
                sourceHash = sourceHash,
                timestampSeconds = 1_700_000_001.0,
                title = "",
                content = "",
                fields = fields,
            ),
            sender,
        )
        val unpacked = LxmfCodec.unpackDirect(packed.fullBytes) { sender }
        assertNotNull(unpacked)
        assertTrue(unpacked.signatureValid)

        val decoded = LxmfInteractionCodec.decodeReaction(unpacked.fields)
        assertNotNull(decoded)
        assertEquals(validTargetHex, decoded.targetHashHex)
        assertEquals(emoji, decoded.emoji)
    }

    @Test
    fun legacyAppExtensionsFallbackDecodesReplyAndReaction() {
        val legacyFields = mapOf<Int, Any?>(
            LxmfConstants.FIELD_APP_EXTENSIONS_LEGACY to mapOf(
                "reply_to" to validTargetHex,
                "reaction_to" to validTargetHex,
                "emoji" to "🔥",
            ),
        )
        val reply = LxmfInteractionCodec.decodeReply(legacyFields)
        assertNotNull(reply)
        assertEquals(validTargetHex, reply.replyToHashHex)
        assertEquals("", reply.replyQuote)

        val reaction = LxmfInteractionCodec.decodeReaction(legacyFields)
        assertNotNull(reaction)
        assertEquals(validTargetHex, reaction.targetHashHex)
        assertEquals("🔥", reaction.emoji)
    }

    @Test
    fun invalidHashesAndBlankEmojiFailClosed() {
        assertTrue(LxmfInteractionCodec.encodeReplyFields("deadbeef", "quote").isEmpty())
        assertTrue(LxmfInteractionCodec.encodeReactionFields("not_hex_64", "👍").isEmpty())
        assertTrue(LxmfInteractionCodec.encodeReactionFields(validTargetHex, "   ").isEmpty())

        val malformed = mapOf<Int, Any?>(
            LxmfConstants.FIELD_REPLY_TO to ByteArray(12),
            LxmfConstants.FIELD_REACTION to mapOf(
                LxmfConstants.REACTION_TO to "short",
                LxmfConstants.REACTION_CONTENT to "".toByteArray(Charsets.UTF_8),
            ),
        )
        assertNull(LxmfInteractionCodec.decodeReply(malformed))
        assertNull(LxmfInteractionCodec.decodeReaction(malformed))
    }

    @Test
    fun opportunisticReactionEmitsAndRepliesToCanonicalProofDestination() = runBlocking {
        val alice = RnsIdentity.generate()
        val bob = RnsIdentity.generate()

        val transportBob = RnsTransport()
        val sentFramesFromBob = ArrayList<ByteArray>()
        val bobLoopback = object : RnsInterface {
            private val _in = MutableSharedFlow<ByteArray>(extraBufferCapacity = 32)
            override val id: String = "mem_bob"
            override val name: String = "Memory Bob"
            override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
            override val bitrateBps: Long = 1_000_000L
            override val isOnline: Boolean = true
            override var txBytes: Long = 0L
            override var rxBytes: Long = 0L
            override val incomingFrames: Flow<ByteArray> = _in.asSharedFlow()
            override suspend fun start() = Unit
            override suspend fun stop() = Unit
            override suspend fun sendFrame(frame: ByteArray): Boolean {
                txBytes += frame.size
                synchronized(sentFramesFromBob) { sentFramesFromBob.add(frame) }
                return true
            }
            fun push(raw: ByteArray) {
                rxBytes += raw.size
                _in.tryEmit(raw)
            }
        }
        transportBob.registerInterface(bobLoopback)

        val bobRouter = LxmfRouter(transportBob, bob, "Bob")
        bobRouter.start()
        val aliceLxmfDest = RnsDestination.destinationHash(alice, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        transportBob.pathTable.rememberIdentity(aliceLxmfDest, alice)

        val fields = LxmfInteractionCodec.encodeReactionFields(validTargetHex, "🔥")
        val packed = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = bobRouter.deliveryDestHash,
                sourceHash = aliceLxmfDest,
                timestampSeconds = 1_700_000_050.0,
                title = "",
                content = "",
                fields = fields,
            ),
            alice,
        )
        val encrypted = bob.encrypt(packed.opportunisticBytes)
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            destinationType = RnsConstants.DEST_SINGLE,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = bobRouter.deliveryDestHash,
            context = RnsConstants.CONTEXT_NONE,
            data = encrypted,
        )

        val inboundDeferred = async {
            withTimeout(3_000L) { bobRouter.inboundMessages.first() }
        }
        kotlinx.coroutines.delay(50L)
        bobLoopback.push(pkt.pack())

        val inbound = inboundDeferred.await()
        assertTrue(inbound.signatureValid)
        val decoded = LxmfInteractionCodec.decodeReaction(inbound.fields)
        assertNotNull(decoded)
        assertEquals(validTargetHex, decoded.targetHashHex)
        assertEquals("🔥", decoded.emoji)

        // Verify PKT_PROOF targets canonical 16-byte ProofDestination (truncated packetHash), NOT aliceLxmfDest
        kotlinx.coroutines.delay(50L)
        val proofRaw = synchronized(sentFramesFromBob) { sentFramesFromBob.lastOrNull() }
        assertNotNull(proofRaw)
        val proofPkt = RnsPacket.unpack(proofRaw)
        assertNotNull(proofPkt)
        assertEquals(RnsConstants.PKT_PROOF, proofPkt.packetType)
        assertContentEquals(pkt.withIncrementedHop().truncatedHash(), proofPkt.destinationHash)

        transportBob.shutdown()
    }

    @Test
    fun implicit64ByteProofCompletesOpportunisticSendImmediately() = runBlocking {
        val alice = RnsIdentity.generate()
        val bob = RnsIdentity.generate()
        val bobLxmfDest = RnsDestination.destinationHash(bob, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val transportAlice = RnsTransport()
        val aliceIface = object : RnsInterface {
            private val _in = MutableSharedFlow<ByteArray>(extraBufferCapacity = 32)
            override val id: String = "mem_alice"
            override val name: String = "Memory Alice"
            override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
            override val bitrateBps: Long = 1_000_000L
            override val isOnline: Boolean = true
            override var txBytes: Long = 0L
            override var rxBytes: Long = 0L
            override val incomingFrames: Flow<ByteArray> = _in.asSharedFlow()
            override suspend fun start() = Unit
            override suspend fun stop() = Unit
            override suspend fun sendFrame(frame: ByteArray): Boolean {
                txBytes += frame.size
                val sentPkt = RnsPacket.unpack(frame)
                if (sentPkt != null && sentPkt.packetType == RnsConstants.PKT_DATA) {
                    // Simulate standard RNS 64-byte implicit proof (sig only, dest = 16B truncated packet hash)
                    val pktHash = sentPkt.packetHash()
                    val sig = bob.sign(pktHash)
                    val proof = RnsPacket(
                        headerType = RnsConstants.HEADER_1,
                        destinationType = RnsConstants.DEST_SINGLE,
                        packetType = RnsConstants.PKT_PROOF,
                        destinationHash = pktHash.copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES),
                        data = sig,
                    )
                    _in.tryEmit(proof.pack())
                }
                return true
            }
        }
        transportAlice.registerInterface(aliceIface)
        transportAlice.pathTable.rememberIdentity(bobLxmfDest, bob)

        val router = LxmfRouter(transportAlice, alice, "Alice")
        router.start()

        val result = router.sendMessage(
            destinationHash16 = bobLxmfDest,
            fields = LxmfInteractionCodec.encodeReactionFields(validTargetHex, "👍"),
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, result.outcome)

        transportAlice.shutdown()
    }

    @Test
    fun extractHashHexAcceptsAsciiHexBytesAndStringKeyedReactionMap() {
        val fields = mapOf<Int, Any?>(
            LxmfConstants.FIELD_REACTION to mapOf(
                "reaction_to" to validTargetHex.uppercase().toByteArray(Charsets.UTF_8),
                "emoji" to "👌".toByteArray(Charsets.UTF_8),
            ),
        )
        val decoded = LxmfInteractionCodec.decodeReaction(fields)
        assertNotNull(decoded)
        assertEquals(validTargetHex, decoded.targetHashHex)
        assertEquals("👌", decoded.emoji)
    }

    @Test
    fun sendMessageInvokesOnMessageHashComputedBeforeTransmitWithCanonicalHash() = runBlocking {
        val alice = RnsIdentity.generate()
        val bob = RnsIdentity.generate()
        val bobLxmfDest = RnsDestination.destinationHash(bob, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val transportAlice = RnsTransport()
        var hashAtSendTime: String? = null
        var unpackedHashOnWire: String? = null
        val aliceIface = object : RnsInterface {
            private val _in = MutableSharedFlow<ByteArray>(extraBufferCapacity = 32)
            override val id: String = "mem_alice_prehash"
            override val name: String = "Memory Alice PreHash"
            override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
            override val bitrateBps: Long = 1_000_000L
            override val isOnline: Boolean = true
            override var txBytes: Long = 0L
            override var rxBytes: Long = 0L
            override val incomingFrames: Flow<ByteArray> = _in.asSharedFlow()
            override suspend fun start() = Unit
            override suspend fun stop() = Unit
            override suspend fun sendFrame(frame: ByteArray): Boolean {
                txBytes += frame.size
                val sentPkt = RnsPacket.unpack(frame)
                if (sentPkt != null && sentPkt.packetType == RnsConstants.PKT_DATA) {
                    assertNotNull(hashAtSendTime)
                    val plainOpp = bob.decrypt(sentPkt.data)
                    assertNotNull(plainOpp)
                    val unpacked = LxmfCodec.unpackOpportunistic(bobLxmfDest, plainOpp) { alice }
                    assertNotNull(unpacked)
                    unpackedHashOnWire = unpacked.messageHashHex

                    val pktHash = sentPkt.packetHash()
                    val sig = bob.sign(pktHash)
                    _in.tryEmit(
                        RnsPacket(
                            headerType = RnsConstants.HEADER_1,
                            destinationType = RnsConstants.DEST_SINGLE,
                            packetType = RnsConstants.PKT_PROOF,
                            destinationHash = pktHash.copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES),
                            data = sig,
                        ).pack(),
                    )
                }
                return true
            }
        }
        transportAlice.registerInterface(aliceIface)
        transportAlice.pathTable.rememberIdentity(bobLxmfDest, bob)

        val router = LxmfRouter(transportAlice, alice, "Alice")
        router.start()

        val result = router.sendMessage(
            destinationHash16 = bobLxmfDest,
            content = "Test pre-transmit canonical hash",
            onMessageHashComputed = { h -> hashAtSendTime = h },
        )

        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, result.outcome)
        assertNotNull(hashAtSendTime)
        assertEquals(64, hashAtSendTime!!.length)
        assertEquals(result.messageHashHex, hashAtSendTime)
        assertEquals(unpackedHashOnWire, hashAtSendTime)

        transportAlice.shutdown()
    }

    @Test
    fun reactionRemovalEncodesField0x45AndRoundTripsThroughLxmfCodec() {
        val sender = RnsIdentity.generate()
        val recipient = RnsIdentity.generate()
        val sourceHash = RnsDestination.destinationHash(sender, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val destHash = RnsDestination.destinationHash(recipient, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val fields = LxmfInteractionCodec.encodeReactionFields(validTargetHex, "👍", remove = true)
        assertTrue(fields.containsKey(LxmfConstants.FIELD_REACTION_REMOVE))
        assertTrue(!fields.containsKey(LxmfConstants.FIELD_REACTION))

        val packed = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = destHash,
                sourceHash = sourceHash,
                timestampSeconds = 1_700_000_200.0,
                title = "",
                content = "",
                fields = fields,
            ),
            sender,
        )
        val unpacked = LxmfCodec.unpackDirect(packed.fullBytes) { sender }
        assertNotNull(unpacked)
        assertTrue(unpacked.signatureValid)

        val decoded = LxmfInteractionCodec.decodeReaction(unpacked.fields)
        assertNotNull(decoded)
        assertEquals(validTargetHex, decoded.targetHashHex)
        assertEquals("👍", decoded.emoji)
        assertTrue(decoded.isRemoval)
    }

    @Test
    fun reactionAddRemainsCanonicalField0x40AndSupportsActionRemoveFallback() {
        val addFields = LxmfInteractionCodec.encodeReactionFields(validTargetHex, "❤️", remove = false)
        assertTrue(addFields.containsKey(LxmfConstants.FIELD_REACTION))
        val decodedAdd = LxmfInteractionCodec.decodeReaction(addFields)
        assertNotNull(decodedAdd)
        assertEquals(false, decodedAdd.isRemoval)

        val actionIntRemove = mapOf<Int, Any?>(
            LxmfConstants.FIELD_REACTION to mapOf(
                LxmfConstants.REACTION_TO to RelaisCryptoPrimitives.hexToBytes(validTargetHex),
                LxmfConstants.REACTION_CONTENT to "🎉".toByteArray(Charsets.UTF_8),
                LxmfConstants.REACTION_ACTION to LxmfConstants.REACTION_ACTION_REMOVE,
            ),
        )
        val decInt = LxmfInteractionCodec.decodeReaction(actionIntRemove)
        assertNotNull(decInt)
        assertTrue(decInt.isRemoval)
        assertEquals("🎉", decInt.emoji)

        val actionStrRemove = mapOf<Int, Any?>(
            LxmfConstants.FIELD_REACTION to mapOf(
                LxmfConstants.REACTION_TO to validTargetHex,
                LxmfConstants.REACTION_CONTENT to "😮",
                "action" to "remove",
            ),
        )
        val decStr = LxmfInteractionCodec.decodeReaction(actionStrRemove)
        assertNotNull(decStr)
        assertTrue(decStr.isRemoval)
        assertEquals("😮", decStr.emoji)
    }
}
