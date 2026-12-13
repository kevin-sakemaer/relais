package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class InboundMediaResourceInterOpTest {

    @Test
    fun compressedBzip2Resource_decompressesVerifiesHashAndProves() = runBlocking {
        val (ifaceA, ifaceB) = linkedCable("bz2")
        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val tA = RnsTransport().apply { registerInterface(ifaceA) }
        val tB = RnsTransport().apply { registerInterface(ifaceB) }

        val received = CompletableDeferred<ByteArray>()
        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(tB, reqPkt, idB, ifaceId) { link ->
                        val rx = RnsResourceReceiver(link) { _, data -> received.complete(data) }
                        link.onResourcePacket = { ctx, payload -> rx.handlePacket(ctx, payload) }
                    }
                },
            ),
        )
        tA.pathTable.rememberIdentity(destB, idB)
        val linkA = RnsLink.createOutbound(tA, destB, idB)
        assertTrue(linkA.establish(5_000L))

        val originalPayload = ("Sideband Ogg/Opus voice message payload repetitive " + "A".repeat(400) + " end").repeat(12).encodeToByteArray()
        val compressed = ByteArrayOutputStream().use { out ->
            BZip2CompressorOutputStream(out).use { bz -> bz.write(originalPayload) }
            out.toByteArray()
        }
        assertTrue(compressed.size < originalPayload.size)

        val salt = RelaisCryptoPrimitives.randomBytes(RnsResourceConstants.RANDOM_HASH_SIZE)
        val streamPlain = salt + compressed
        val encrypted = linkA.encryptBytes(streamPlain)!!
        val randomHash = ByteArray(4) { 0x42 }
        val resourceHash = RelaisCryptoPrimitives.sha256(originalPayload + randomHash)
        val expectedProof = RelaisCryptoPrimitives.sha256(originalPayload + resourceHash)

        val sdu = RnsResourceConstants.SDU
        val parts = (0 until encrypted.size step sdu).map { off ->
            encrypted.copyOfRange(off, minOf(off + sdu, encrypted.size))
        }
        val mapHashes = parts.map { RnsResourceSender.computeMapHash(it, randomHash) }
        val advBytes = MinimalMsgPack.pack(
            linkedMapOf<String, Any?>(
                "t" to encrypted.size.toLong(),
                "d" to originalPayload.size.toLong(),
                "n" to parts.size.toLong(),
                "h" to resourceHash,
                "r" to randomHash,
                "o" to resourceHash,
                "i" to 1L,
                "l" to 1L,
                "q" to null,
                "f" to (RnsResourceConstants.FLAG_ENCRYPTED or RnsResourceConstants.FLAG_COMPRESSED).toLong(),
                "m" to mapHashes.fold(ByteArrayOutputStream()) { acc, h -> acc.write(h); acc }.toByteArray(),
            ),
        )

        val proofDeferred = CompletableDeferred<ByteArray>()
        linkA.onResourcePacket = { ctx, data ->
            when (ctx) {
                RnsConstants.CONTEXT_RESOURCE_REQ -> {
                    for (part in parts) {
                        linkA.sendRaw(RnsConstants.CONTEXT_RESOURCE, part)
                    }
                }
                RnsConstants.CONTEXT_RESOURCE_PRF -> proofDeferred.complete(data)
            }
        }
        assertTrue(linkA.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_ADV, advBytes))

        val outBytes = withTimeout(5_000L) { received.await() }
        val prf = withTimeout(5_000L) { proofDeferred.await() }
        assertArrayEquals(originalPayload, outBytes)
        assertArrayEquals(resourceHash, prf.copyOfRange(0, 32))
        assertArrayEquals(expectedProof, prf.copyOfRange(32, 64))

        linkA.close()
        tA.shutdown()
        tB.shutdown()
    }

    @Test
    fun highMtuLinkNegotiation_accepts1196ByteAutoInterfaceResourcePartsAndClampsExcessiveMtu() = runBlocking {
        val (ifaceA, ifaceB) = linkedCable("highmtu")
        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val tA = RnsTransport().apply { registerInterface(ifaceA) }
        val tB = RnsTransport().apply { registerInterface(ifaceB) }

        val received = CompletableDeferred<ByteArray>()
        var responderMtu = 0
        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(tB, reqPkt, idB, ifaceId) { link ->
                        responderMtu = link.mtu
                        val rx = RnsResourceReceiver(link) { _, data -> received.complete(data) }
                        link.onResourcePacket = { ctx, payload -> rx.handlePacket(ctx, payload) }
                    }
                },
            ),
        )
        tA.pathTable.rememberIdentity(destB, idB)

        // Manually send a LINKREQUEST advertising AutoInterface HW_MTU = 1196
        val linkA = RnsLink.createOutbound(tA, destB, idB)
        // Perform handshake with custom 1196 MTU LR packet via RnsLinkWireCodec
        val xPub = linkA.currentX25519Pair.publicKey
        val edPub = linkA.initiatorEd25519Public32!!
        val sig1196 = RnsLinkWireCodec.encodeSignallingBytes(1196)
        val lrPayload = xPub + edPub + sig1196
        val lrPkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            destinationType = RnsConstants.DEST_SINGLE,
            packetType = RnsConstants.PKT_LINKREQUEST,
            destinationHash = destB,
            data = lrPayload,
        )
        linkA.markHandshakeStarted()
        linkA.registerWithComputedId(RnsLink.computeLinkIdFromRequest(lrPkt))
        assertTrue(tA.sendPacket(lrPkt))
        assertTrue(withTimeout(5_000L) { linkA.awaitHandshakeCompletion() })
        assertEquals(1196, linkA.mtu)
        assertEquals(1196, responderMtu)

        // Transfer with 1160-byte SDU parts (> 500+64 legacy unpack limit)
        val payload = ByteArray(4096) { (it * 7 + 3).toByte() }
        val ok = RnsResourceSender(linkA, payload, partSize = 1160).apply {
            // Confirm parts actually exceed legacy 564B limit
        }
        // Build parts > 564 bytes using custom part slice
        val randomHash = ByteArray(4) { 0x19 }
        val salt = ByteArray(4) { 0x07 }
        val encrypted = linkA.encryptBytes(salt + payload)!!
        val sdu1160 = 1160
        val largeParts = (0 until encrypted.size step sdu1160).map { off ->
            encrypted.copyOfRange(off, minOf(off + sdu1160, encrypted.size))
        }
        assertTrue(largeParts.first().size > 600)
        val resHash = RelaisCryptoPrimitives.sha256(payload + randomHash)
        val advBytes = MinimalMsgPack.pack(
            linkedMapOf<String, Any?>(
                "t" to encrypted.size.toLong(),
                "d" to payload.size.toLong(),
                "n" to largeParts.size.toLong(),
                "h" to resHash,
                "r" to randomHash,
                "o" to resHash,
                "i" to 1L,
                "l" to 1L,
                "q" to null,
                "f" to RnsResourceConstants.FLAG_ENCRYPTED.toLong(),
                "m" to largeParts.map { RnsResourceSender.computeMapHash(it, randomHash) }
                    .fold(ByteArrayOutputStream()) { acc, b -> acc.write(b); acc }.toByteArray(),
            ),
        )
        linkA.onResourcePacket = { ctx, _ ->
            if (ctx == RnsConstants.CONTEXT_RESOURCE_REQ) {
                for (p in largeParts) linkA.sendRaw(RnsConstants.CONTEXT_RESOURCE, p)
            }
        }
        assertTrue(linkA.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_ADV, advBytes))
        assertArrayEquals(payload, withTimeout(5_000L) { received.await() })

        // Verify excessive MTU (262144) is clamped to MAX_LINK_MTU
        val decodedExcessive = RnsLinkWireCodec.decodeSignalling(RnsLinkWireCodec.encodeSignallingBytes(262_144))
        assertNotNull(decodedExcessive)
        linkA.updateNegotiatedMtu(decodedExcessive!!.first)
        assertEquals(RnsConstants.MAX_LINK_MTU, linkA.mtu)

        linkA.close()
        tA.shutdown()
        tB.shutdown()
    }

    @Test
    fun multiWindowTransferWithPacketLossAndHmu_recoversViaWatchdogAndMatchesPythonSequencing() = runBlocking {
        val (ifaceA, ifaceB) = linkedCable("lossy")
        // Drop first 2 RESOURCE packets and 1 HMU packet
        val droppedRes = AtomicInteger(0)
        val droppedHmu = AtomicInteger(0)
        ifaceA.dropOutboundFilter = { frame ->
            val pkt = RnsPacket.unpack(frame)
            if (pkt != null && pkt.context == RnsConstants.CONTEXT_RESOURCE && droppedRes.incrementAndGet() <= 2) {
                true
            } else if (pkt != null && pkt.context == RnsConstants.CONTEXT_RESOURCE_HMU && droppedHmu.incrementAndGet() == 1) {
                true
            } else {
                false
            }
        }

        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val tA = RnsTransport().apply { registerInterface(ifaceA) }
        val tB = RnsTransport().apply { registerInterface(ifaceB) }

        val received = CompletableDeferred<ByteArray>()
        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(tB, reqPkt, idB, ifaceId) { link ->
                        val rx = RnsResourceReceiver(link) { _, data -> received.complete(data) }
                        link.onResourcePacket = { ctx, payload -> rx.handlePacket(ctx, payload) }
                    }
                },
            ),
        )
        tA.pathTable.rememberIdentity(destB, idB)
        val linkA = RnsLink.createOutbound(tA, destB, idB)
        assertTrue(linkA.establish(5_000L))

        // > 40KB => > 85 parts (> HASHMAP_MAX_LEN = 74), forcing HMU segment 0 + 1
        val payload = ByteArray(42_000) { ((it * 31) and 0xFF).toByte() }
        val randomHash = ByteArray(4) { 0x7E }
        val salt = ByteArray(4) { 0x3C }
        val encrypted = linkA.encryptBytes(salt + payload)!!
        val sdu = RnsResourceConstants.SDU
        val parts = (0 until encrypted.size step sdu).map { off ->
            encrypted.copyOfRange(off, minOf(off + sdu, encrypted.size))
        }
        assertTrue(parts.size > RnsResourceConstants.HASHMAP_MAX_LEN)
        val mapHashes = parts.map { RnsResourceSender.computeMapHash(it, randomHash) }
        val resHash = RelaisCryptoPrimitives.sha256(payload + randomHash)
        val expectedProof = RelaisCryptoPrimitives.sha256(payload + resHash)

        val sequencingErrors = CopyOnWriteArrayList<String>()
        val proofDone = CompletableDeferred<Boolean>()
        var minH = 0
        linkA.onResourcePacket = { ctx, data ->
            when (ctx) {
                RnsConstants.CONTEXT_RESOURCE_REQ -> {
                    val flag = data[0].toInt() and 0xFF
                    var pos = 1
                    val lastMh = if (flag == RnsResourceConstants.HASHMAP_IS_EXHAUSTED) {
                        data.copyOfRange(1, 5).also { pos += 4 }
                    } else null
                    pos += 32 // skip hash
                    val reqSet = HashSet<String>()
                    while (pos + 4 <= data.size) {
                        reqSet += RelaisCryptoPrimitives.toHexLower(data.copyOfRange(pos, pos + 4))
                        pos += 4
                    }
                    for (i in parts.indices) {
                        if (RelaisCryptoPrimitives.toHexLower(mapHashes[i]) in reqSet) {
                            linkA.sendRaw(RnsConstants.CONTEXT_RESOURCE, parts[i])
                        }
                    }
                    if (flag == RnsResourceConstants.HASHMAP_IS_EXHAUSTED || flag == RnsResourceConstants.HASHMAP_IS_EMPTY) {
                        val segment = if (flag == RnsResourceConstants.HASHMAP_IS_EMPTY) 0 else {
                            var pIdx = minH
                            for (i in minH until mapHashes.size) {
                                pIdx++
                                if (mapHashes[i].contentEquals(lastMh)) break
                            }
                            if (pIdx % RnsResourceConstants.HASHMAP_MAX_LEN != 0) {
                                sequencingErrors += "part_index=$pIdx not multiple of ${RnsResourceConstants.HASHMAP_MAX_LEN}"
                            }
                            minH = maxOf(pIdx - 1 - RnsResourceConstants.WINDOW_FAST, 0)
                            pIdx / RnsResourceConstants.HASHMAP_MAX_LEN
                        }
                        val hStart = segment * RnsResourceConstants.HASHMAP_MAX_LEN
                        val hEnd = minOf((segment + 1) * RnsResourceConstants.HASHMAP_MAX_LEN, mapHashes.size)
                        val slice = ByteArrayOutputStream().apply {
                            for (i in hStart until hEnd) write(mapHashes[i])
                        }.toByteArray()
                        val hmu = resHash + MinimalMsgPack.pack(listOf<Any>(segment.toLong(), slice))
                        linkA.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_HMU, hmu)
                    }
                }
                RnsConstants.CONTEXT_RESOURCE_PRF -> {
                    if (data.size >= 64 && data.copyOfRange(32, 64).contentEquals(expectedProof)) {
                        proofDone.complete(true)
                    }
                }
            }
        }

        // Emulate Python deferred HMU (empty "m" in ADV, triggers HASHMAP_IS_EMPTY first)
        val advBytes = MinimalMsgPack.pack(
            linkedMapOf<String, Any?>(
                "t" to encrypted.size.toLong(),
                "d" to payload.size.toLong(),
                "n" to parts.size.toLong(),
                "h" to resHash,
                "r" to randomHash,
                "o" to resHash,
                "i" to 1L,
                "l" to 1L,
                "q" to null,
                "f" to RnsResourceConstants.FLAG_ENCRYPTED.toLong(),
                "m" to ByteArray(0),
            ),
        )
        assertTrue(linkA.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_ADV, advBytes))

        val outBytes = withTimeout(12_000L) { received.await() }
        assertTrue(withTimeout(5_000L) { proofDone.await() })
        assertTrue("Sequencing errors: $sequencingErrors", sequencingErrors.isEmpty())
        assertArrayEquals(payload, outBytes)

        linkA.close()
        tA.shutdown()
        tB.shutdown()
    }

    @Test
    fun multiSegmentSplitAndMetadataResource_stripsMetadataAndReassemblesSegments() = runBlocking {
        val (ifaceA, ifaceB) = linkedCable("splitmeta")
        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val tA = RnsTransport().apply { registerInterface(ifaceA) }
        val tB = RnsTransport().apply { registerInterface(ifaceB) }

        val completed = CompletableDeferred<Pair<ByteArray, ByteArray>>()
        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(tB, reqPkt, idB, ifaceId) { link ->
                        val rx = RnsResourceReceiver(link) { h, data -> completed.complete(h to data) }
                        link.onResourcePacket = { ctx, payload -> rx.handlePacket(ctx, payload) }
                    }
                },
            ),
        )
        tA.pathTable.rememberIdentity(destB, idB)
        val linkA = RnsLink.createOutbound(tA, destB, idB)
        assertTrue(linkA.establish(5_000L))

        val metaPacked = MinimalMsgPack.pack(mapOf("filename" to "video.mp4"))
        val metaPrefix = ByteArray(3 + metaPacked.size).also {
            it[0] = ((metaPacked.size ushr 16) and 0xFF).toByte()
            it[1] = ((metaPacked.size ushr 8) and 0xFF).toByte()
            it[2] = (metaPacked.size and 0xFF).toByte()
            System.arraycopy(metaPacked, 0, it, 3, metaPacked.size)
        }
        val bodySeg1 = "first-segment-video-bytes-".repeat(20).encodeToByteArray()
        val bodySeg2 = "second-segment-video-bytes-".repeat(20).encodeToByteArray()
        val fullSeg1 = metaPrefix + bodySeg1

        suspend fun sendSegment(segPayload: ByteArray, segIdx: Int, totalSegs: Int, origHashOverride: ByteArray?): ByteArray {
            val rnd = ByteArray(4) { segIdx.toByte() }
            val h = RelaisCryptoPrimitives.sha256(segPayload + rnd)
            val orig = origHashOverride ?: h
            val salt = ByteArray(4) { 0x11 }
            val enc = linkA.encryptBytes(salt + segPayload)!!
            val sdu = RnsResourceConstants.SDU
            val parts = (0 until enc.size step sdu).map { enc.copyOfRange(it, minOf(it + sdu, enc.size)) }
            val mhs = parts.map { RnsResourceSender.computeMapHash(it, rnd) }
            val flags = RnsResourceConstants.FLAG_ENCRYPTED or
                RnsResourceConstants.FLAG_SPLIT or
                RnsResourceConstants.FLAG_HAS_METADATA
            val adv = MinimalMsgPack.pack(
                linkedMapOf<String, Any?>(
                    "t" to enc.size.toLong(),
                    "d" to segPayload.size.toLong(),
                    "n" to parts.size.toLong(),
                    "h" to h,
                    "r" to rnd,
                    "o" to orig,
                    "i" to segIdx.toLong(),
                    "l" to totalSegs.toLong(),
                    "q" to null,
                    "f" to flags.toLong(),
                    "m" to mhs.fold(ByteArrayOutputStream()) { acc, b -> acc.write(b); acc }.toByteArray(),
                ),
            )
            val segDone = CompletableDeferred<Boolean>()
            linkA.onResourcePacket = { ctx, data ->
                when (ctx) {
                    RnsConstants.CONTEXT_RESOURCE_REQ -> for (p in parts) linkA.sendRaw(RnsConstants.CONTEXT_RESOURCE, p)
                    RnsConstants.CONTEXT_RESOURCE_PRF -> if (data.size >= 64) segDone.complete(true)
                }
            }
            assertTrue(linkA.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_ADV, adv))
            assertTrue(withTimeout(5_000L) { segDone.await() })
            return orig
        }

        val origHash = sendSegment(fullSeg1, 1, 2, null)
        assertFalse(completed.isCompleted)
        sendSegment(bodySeg2, 2, 2, origHash)

        val (finalHash, combined) = withTimeout(5_000L) { completed.await() }
        assertArrayEquals(origHash, finalHash)
        assertArrayEquals(bodySeg1 + bodySeg2, combined)

        linkA.close()
        tA.shutdown()
        tB.shutdown()
    }

    @Test
    fun lxmfAttachmentsCodec_decodesByteArrayNamesSanitizesPathsAndRecognizesAudioModes() {
        val fields = linkedMapOf<Int, Any?>(
            LxmfConstants.FIELD_IMAGE to listOf("JPG".encodeToByteArray(), byteArrayOf(1, 2, 3)),
            LxmfConstants.FIELD_AUDIO to listOf(0x16L, "OggS-test".encodeToByteArray()),
            LxmfConstants.FIELD_FILE_ATTACHMENTS to listOf(
                listOf("../../evil/clip.mp4".encodeToByteArray(), byteArrayOf(4, 5, 6)),
            ),
        )
        val decoded = LxmfAttachmentsCodec.decodeFields(fields)
        assertEquals("jpg", decoded.image?.formatExt)
        assertEquals(0x16, decoded.audio?.mode)
        assertEquals("clip.mp4", decoded.files.single().fileName)
        assertTrue(LxmfAttachmentsCodec.isOpusMode(0x16))
        assertTrue(LxmfAttachmentsCodec.isCodec2Mode(0x04))
        assertEquals("image/jpeg", LxmfAttachmentsCodec.normalizeImageMime("jpg"))
    }

    private fun linkedCable(prefix: String): Pair<LossyCableInterface, LossyCableInterface> {
        val a = LossyCableInterface("$prefix-a")
        val b = LossyCableInterface("$prefix-b")
        a.peer = b
        b.peer = a
        return a to b
    }

    private class LossyCableInterface(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 1_000_000L
        override val isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        var dropOutboundFilter: ((ByteArray) -> Boolean)? = null
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        lateinit var peer: LossyCableInterface
        override suspend fun start() = Unit
        override suspend fun stop() = Unit
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            txBytes += frame.size
            if (dropOutboundFilter?.invoke(frame) == true) return true
            peer.rxBytes += frame.size
            peer._incoming.emit(frame)
            return true
        }
    }
}
