package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.Ed25519
import fr.sakemaer.relais.reticulum.crypto.Ed25519Streaming
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.crypto.StreamedBinary
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsResourceConstants
import fr.sakemaer.relais.reticulum.rns.RnsResourceFileStream
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class LxmfStreamingCodecAndResourceTest {

    private class InMemoryCableInterface(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 10_000_000L
        private val online = AtomicBoolean(true)
        override val isOnline: Boolean get() = online.get()
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        lateinit var peer: InMemoryCableInterface
        override suspend fun start() = Unit
        override suspend fun stop() { online.set(false) }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            txBytes += frame.size
            peer.rxBytes += frame.size
            return peer._incoming.tryEmit(frame.copyOf())
        }
    }

    @Test
    fun ed25519StreamingMatchesInMemorySignAndVerifyBitForBit() {
        val kp = Ed25519.generateKeyPair()
        val dir = Files.createTempDirectory("relais_ed_stream_").toFile()
        try {
            val file = File(dir, "payload.bin")
            val body = ByteArray(150_000) { ((it * 17 + 3) % 251).toByte() }
            file.writeBytes(byteArrayOf(1, 2, 3, 4) + body + byteArrayOf(9, 8))
            val p1 = "prefix-one".toByteArray()
            val suf = "suffix".toByteArray()

            val expectedSig = Ed25519.signParts(kp.seed, p1, body, suf)
            val streamSig = Ed25519Streaming.signFileSlice(kp.seed, listOf(p1), file, 4L, body.size.toLong(), listOf(suf))
            assertArrayEquals(expectedSig, streamSig)
            assertTrue(Ed25519Streaming.verifyFileSlice(kp.publicKey, streamSig, listOf(p1), file, 4L, body.size.toLong(), listOf(suf)))
            val tampered = streamSig.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
            assertFalse(Ed25519Streaming.verifyFileSlice(kp.publicKey, tampered, listOf(p1), file, 4L, body.size.toLong(), listOf(suf)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lxmfStreamingPackDirectMatchesInMemoryWireBytes() {
        val dir = Files.createTempDirectory("relais_lxmf_stream_").toFile()
        try {
            val alice = RnsIdentity.generate()
            val bob = RnsIdentity.generate()
            val srcDest = RnsDestination.destinationHash(alice, "lxmf", "delivery")
            val dstDest = RnsDestination.destinationHash(bob, "lxmf", "delivery")
            val binBytes = ByteArray(400_000) { ((it * 29 + 5) % 253).toByte() }
            val binFile = File(dir, "clip.mp4").apply { writeBytes(binBytes) }
            val stampBytes = ByteArray(32) { 0x42 }

            // Without stamp
            val memMsg = LxmfMessage(
                destinationHash = dstDest,
                sourceHash = srcDest,
                timestampSeconds = 1_760_000_000.5,
                title = "t",
                content = "hi video",
                fields = LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment("clip.mp4", binBytes))),
            )
            val memPacked = LxmfCodec.packDirect(memMsg, alice)
            val streamMsg = memMsg.copy(fields = LxmfAttachmentsCodec.encodeStreamedFileField("clip.mp4", StreamedBinary(binFile)))
            val outUnstamped = File(dir, "unstamped.lxm")
            val streamPacked = LxmfStreamingCodec.packDirectToFile(streamMsg, alice, outUnstamped)
            assertArrayEquals(memPacked.messageHash, streamPacked.messageHash)
            assertArrayEquals(memPacked.signature, streamPacked.signature)
            assertArrayEquals(memPacked.fullBytes, outUnstamped.readBytes())

            // With stamp (including appendStampInPlace)
            val memStamped = LxmfCodec.packDirect(memMsg.copy(stamp = stampBytes), alice)
            val outStamped = File(dir, "stamped.lxm")
            LxmfStreamingCodec.packDirectToFile(streamMsg, alice, outStamped)
            LxmfStreamingCodec.appendStampInPlace(outStamped, stampBytes)
            assertArrayEquals(memStamped.fullBytes, outStamped.readBytes())

            val spool = File(dir, "rx_spool")
            val decoded = LxmfStreamingCodec.unpackDirectFromFile(outStamped, spool, { alice })
            assertNotNull(decoded)
            assertTrue(decoded!!.signatureValid)
            assertArrayEquals(memMsg.destinationHash, decoded.destinationHash)
            assertArrayEquals(stampBytes, decoded.stamp)
            val att = LxmfAttachmentsCodec.decodeFields(decoded.fields)
            assertEquals(1, att.files.size)
            assertNotNull(att.files[0].spooledFilePath)
            assertArrayEquals(binBytes, File(att.files[0].spooledFilePath!!).readBytes())
            LxmfStreamingCodec.cleanupSpooledFiles(decoded.fields)
            assertFalse(File(att.files[0].spooledFilePath!!).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun multiSegmentFileStreamedTransferLoopbackAndUntrustedCancellation() = runBlocking {
        val a = InMemoryCableInterface("cable_a")
        val b = InMemoryCableInterface("cable_b")
        a.peer = b; b.peer = a
        val tA = RnsTransport(); val tB = RnsTransport()
        tA.registerInterface(a); tB.registerInterface(b)
        val alice = RnsIdentity.generate()
        val bob = RnsIdentity.generate()
        val srcDest = RnsDestination.destinationHash(alice, "lxmf", "delivery")
        val dstDest = RnsDestination.destinationHash(bob, "lxmf", "delivery")
        val dir = Files.createTempDirectory("relais_split_stream_").toFile()
        try {
            val spoolDir = File(dir, "spool").apply { mkdirs() }
            val completedFile = CompletableDeferred<File>()
            val cancelledCount = AtomicInteger(0)
            var allowSender = true

            tB.registerLocalDestination(
                RnsTransport.LocalDestinationHandler(
                    destHash = dstDest,
                    identity = bob,
                    onData = {},
                    onLinkRequest = { reqPkt, ifaceId ->
                        val link = RnsLink.acceptInbound(tB, reqPkt, bob, ifaceId)
                        val receiver = RnsResourceReceiver(
                            link = link,
                            spoolDir = spoolDir,
                            onCompletedFile = { _, file -> completedFile.complete(file) },
                            onSplitFirstSegmentCheck = { firstSeg ->
                                val allowed = allowSender && firstSeg.size >= 32
                                if (!allowed) cancelledCount.incrementAndGet()
                                allowed
                            },
                            onCompleted = { _, _ -> },
                        )
                        link.onResourcePacket = { ctx, plain -> receiver.handlePacket(ctx, plain) }
                    },
                ),
            )
            val waitAnn = async(start = CoroutineStart.UNDISPATCHED) { tA.announces.first() }
            tB.sendPacket(RnsDestination.buildAnnouncePacket(bob, "lxmf", "delivery"))
            withTimeout(3_000L) { waitAnn.await() }

            // 1. Trusted 3.2 MiB split file transfer across 4 segments
            val payloadBytes = ByteArray(3_200_000) { ((it * 13 + 9) % 251).toByte() }
            val expectedSha = MessageDigest.getInstance("SHA-256").digest(payloadBytes)
            val rawVideo = File(dir, "large.mp4").apply { writeBytes(payloadBytes) }
            val lxmTxFile = File(dir, "tx.lxm")
            LxmfStreamingCodec.packDirectToFile(
                LxmfMessage(dstDest, srcDest, 1_760_000_001.0, "", "caption", LxmfAttachmentsCodec.encodeStreamedFileField("large.mp4", StreamedBinary(rawVideo))),
                alice,
                lxmTxFile,
            )
            val link1 = RnsLink.createOutbound(tA, dstDest, bob)
            assertTrue(link1.establish(5_000L))
            assertTrue(RnsResourceFileStream.sendAllFromFile(link1, lxmTxFile, maxSegmentBytes = RnsResourceConstants.MAX_SEGMENT_BYTES, timeoutMs = 20_000L))
            val rxFile = withTimeout(5_000L) { completedFile.await() }
            val decoded = LxmfStreamingCodec.unpackDirectFromFile(rxFile, spoolDir, { alice })
            assertNotNull(decoded)
            assertTrue(decoded!!.signatureValid)
            val rxFileAtt = LxmfAttachmentsCodec.decodeFields(decoded.fields).files.single()
            assertEquals(payloadBytes.size.toLong(), rxFileAtt.byteSize)
            assertArrayEquals(expectedSha, MessageDigest.getInstance("SHA-256").digest(File(rxFileAtt.spooledFilePath!!).readBytes()))
            LxmfStreamingCodec.cleanupSpooledFiles(decoded.fields)
            rxFile.delete()
            link1.close()

            // 2. Untrusted split upload cancelled after segment 1 via RCL; untrusted single decode skips attachment
            allowSender = false
            val link2 = RnsLink.createOutbound(tA, dstDest, bob)
            assertTrue(link2.establish(5_000L))
            assertFalse(RnsResourceFileStream.sendAllFromFile(link2, lxmTxFile, maxSegmentBytes = RnsResourceConstants.MAX_SEGMENT_BYTES, timeoutMs = 15_000L))
            assertTrue(cancelledCount.get() >= 1)
            val stripped = LxmfStreamingCodec.unpackDirectFromFile(lxmTxFile, spoolDir, { alice }, allowAttachmentsForSender = { false })
            assertNotNull(stripped)
            assertEquals("caption", stripped!!.content)
            assertNull(stripped.fields[LxmfConstants.FIELD_FILE_ATTACHMENTS])
            assertTrue(spoolDir.listFiles().orEmpty().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resourceAndAttachmentLimitsAllowOneGiB() {
        assertEquals(1_073_741_824, LxmfAttachmentsCodec.MAX_FILE_ATTACHMENT_BYTES)
        assertTrue(RnsResourceConstants.MAX_SPLIT_TOTAL_BYTES > LxmfAttachmentsCodec.MAX_FILE_ATTACHMENT_BYTES)
    }
}
