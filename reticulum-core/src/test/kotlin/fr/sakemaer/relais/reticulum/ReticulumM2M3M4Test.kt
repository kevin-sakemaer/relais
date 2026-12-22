package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.nomad.MicronParser
import fr.sakemaer.relais.reticulum.nomad.NomadNetClient
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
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

class ReticulumM2M3M4Test {

    @Test
    fun lxmfAttachmentsCodec_roundTripsImageAudioAndFiles() {
        val img = ByteArray(128) { (it * 3).toByte() }
        val audio = ByteArray(96) { (it + 11).toByte() }
        val doc = "hello reticulum".toByteArray(Charsets.UTF_8)

        val encoded = LxmfAttachmentsCodec.encodeFields(
            image = LxmfAttachmentsCodec.ImageAttachment("jpg", img),
            audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, audio),
            files = listOf(LxmfAttachmentsCodec.FileAttachment("notes.txt", doc)),
        )

        assertTrue(encoded.containsKey(LxmfConstants.FIELD_IMAGE))
        assertTrue(encoded.containsKey(LxmfConstants.FIELD_AUDIO))
        assertTrue(encoded.containsKey(LxmfConstants.FIELD_FILE_ATTACHMENTS))

        val decoded = LxmfAttachmentsCodec.decodeFields(encoded)
        assertNotNull(decoded.image)
        assertEquals("jpg", decoded.image!!.formatExt)
        assertArrayEquals(img, decoded.image!!.bytes)
        assertNotNull(decoded.audio)
        assertEquals(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, decoded.audio!!.mode)
        assertArrayEquals(audio, decoded.audio!!.bytes)
        assertEquals(1, decoded.files.size)
        assertEquals("notes.txt", decoded.files[0].fileName)
        assertArrayEquals(doc, decoded.files[0].bytes)
    }

    @Test
    fun micronParser_parsesHeadingsLinksInputsDividersAndStyles() {
        val markup = """
            # comment line
            >Nomad Tactical Hub
            -
            `c`!`F0f8Welcome`f`` to Mesh
            `[Open Intel`/page/intel.mu`q] `<16|q`default>
        """.trimIndent()

        val nodes = MicronParser.parse(markup)
        assertEquals(4, nodes.size)
        val h = nodes[0] as MicronParser.Node.Heading
        assertEquals(1, h.level)
        assertEquals("Nomad Tactical Hub", (h.spans[0] as MicronParser.Span.Text).text)
        assertTrue(nodes[1] is MicronParser.Node.Divider)

        val p1 = nodes[2] as MicronParser.Node.Paragraph
        assertEquals(MicronParser.Align.CENTER, p1.align)
        val t1 = p1.spans.first { it is MicronParser.Span.Text } as MicronParser.Span.Text
        assertTrue(t1.style.bold)
        assertEquals("#00ff88", t1.style.fgHex)

        val p2 = nodes[3] as MicronParser.Node.Paragraph
        val link = p2.spans.first { it is MicronParser.Span.Link } as MicronParser.Span.Link
        assertEquals("Open Intel", link.label)
        assertEquals("/page/intel.mu", link.target)
        assertEquals(listOf("q"), link.fields)
        val input = p2.spans.first { it is MicronParser.Span.InputField } as MicronParser.Span.InputField
        assertEquals("q", input.fieldName)
        assertEquals("default", input.defaultValue)
        assertEquals(16, input.widthChars)
    }

    @Test
    fun nomadNetClient_parseAddress_handlesFullAndRelativePaths() {
        val hash = "0123456789abcdef0123456789abcdef"
        val full = NomadNetClient.parseAddress("$hash:/page/status.mu")
        assertNotNull(full)
        assertEquals(hash, full!!.nodeHashHex)
        assertEquals("/page/status.mu", full.path)

        val bareHash = NomadNetClient.parseAddress(hash)
        assertEquals(NomadNetClient.DEFAULT_INDEX_PATH, bareHash!!.path)

        val rel = NomadNetClient.parseAddress("sub/page.mu", currentNodeHex = hash)
        assertEquals("/sub/page.mu", rel!!.path)

        assertNull(NomadNetClient.parseAddress("invalid", currentNodeHex = ""))
    }

    @Test
    fun transport_doesNotDeduplicateLinkKeepalives() = runBlocking {
        val (ifaceA, ifaceB) = linkedTestCablePair("ka")
        val bobId = RnsIdentity.generate()
        val bobDest = RnsDestination.destinationHash(bobId, "lxst", "telephony")
        val tAlice = RnsTransport().apply { registerInterface(ifaceA) }
        val tBob = RnsTransport().apply { registerInterface(ifaceB) }

        tBob.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = bobDest,
                identity = bobId,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(tBob, reqPkt, bobId, ifaceId)
                },
            ),
        )
        tAlice.pathTable.rememberIdentity(bobDest, bobId)
        val link = RnsLink.createOutbound(tAlice, bobDest, bobId)
        assertTrue(link.establish(5_000L))

        val rxBefore = ifaceA.rxBytes
        repeat(3) {
            assertTrue(link.sendKeepalive())
            delay(50L)
        }
        // Each 0xFF keepalive triggers a 20-byte 0xFE reply from Bob; all 3 must arrive (>= 60 bytes rx)
        assertTrue("Expected 3 keepalive replies (>=60 bytes), got ${ifaceA.rxBytes - rxBefore}", (ifaceA.rxBytes - rxBefore) >= 60L)
        link.close()
        tAlice.shutdown()
        tBob.shutdown()
    }

    private fun linkedTestCablePair(prefix: String): Pair<LocalCableInterface, LocalCableInterface> {
        val a = LocalCableInterface("$prefix-a")
        val b = LocalCableInterface("$prefix-b")
        a.peer = b
        b.peer = a
        return a to b
    }

    private class LocalCableInterface(
        override val id: String,
    ) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 1_000_000L
        override val isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L

        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        lateinit var peer: LocalCableInterface

        override suspend fun start() = Unit
        override suspend fun stop() = Unit
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            txBytes += frame.size
            peer.rxBytes += frame.size
            peer._incoming.emit(frame)
            return true
        }
    }
}
