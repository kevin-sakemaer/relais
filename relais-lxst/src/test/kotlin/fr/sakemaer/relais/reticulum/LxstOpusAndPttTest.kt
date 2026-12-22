package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.lxst.OpusFrameRepacker
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxstOpusAndPttTest {

    private class MemoryPipeIface(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 1_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val flow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = flow
        var peer: MemoryPipeIface? = null

        override suspend fun start() {}
        override suspend fun stop() {
            isOnline = false
        }

        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            peer?.let {
                it.rxBytes += frame.size
                it.flow.emit(frame.copyOf())
            }
            return true
        }
    }

    @Test
    fun rfc6716RepackerCombinesThree20msFramesIntoExact60msCode3VbrPacket() {
        assertEquals(10.0, OpusFrameRepacker.frameDurationMsFromConfig(0), 1e-6)
        assertEquals(20.0, OpusFrameRepacker.frameDurationMsFromConfig(13), 1e-6) // Hybrid WB 20 ms
        assertEquals(5.0, OpusFrameRepacker.frameDurationMsFromConfig(17), 1e-6)  // NB CELT 5 ms
        assertEquals(20.0, OpusFrameRepacker.frameDurationMsFromConfig(23), 1e-6) // FB CELT 20 ms
        assertEquals(60.0, OpusFrameRepacker.frameDurationMsFromConfig(3), 1e-6)

        // TOC config=23 (48kHz CELT 20ms), stereo=0, code=0 => (23 shl 3) = 0xB8
        val toc20msMono = 0xB8
        val f0 = ByteArray(42) { (it + 1).toByte() }
        val f1 = ByteArray(280) { (it + 7).toByte() } // >= 252 bytes exercises 2-byte RFC 6716 length encoding!
        val f2 = ByteArray(19) { (it + 99).toByte() }

        val p0 = byteArrayOf(toc20msMono.toByte()) + f0
        val p1 = byteArrayOf(toc20msMono.toByte()) + f1
        val p2 = byteArrayOf(toc20msMono.toByte()) + f2

        val repacker = OpusFrameRepacker.Repacker(targetFrameMs = 60)
        assertTrue(repacker.push(p0).isEmpty())
        assertTrue(repacker.push(p1).isEmpty())
        val out = repacker.push(p2)
        assertEquals(1, out.size)

        val wire = out[0]
        assertEquals(0xB8 or 0x03, wire[0].toInt() and 0xFF) // Code 3
        assertEquals(0x83, wire[1].toInt() and 0xFF) // VBR=1, padding=0, M=3

        val parsed = OpusFrameRepacker.parsePacket(wire)
        assertNotNull(parsed)
        assertEquals(60.0, parsed!!.totalDurationMs, 1e-6)
        assertEquals(3, parsed.subFrames.size)
        assertArrayEquals(f0, parsed.subFrames[0])
        assertArrayEquals(f1, parsed.subFrames[1])
        assertArrayEquals(f2, parsed.subFrames[2])

        // Low Latency (20 ms) passes Code 0 20 ms packet through unchanged
        repacker.setTargetFrameMs(20)
        val llOut = repacker.push(p0)
        assertEquals(1, llOut.size)
        assertArrayEquals(p0, llOut[0])
    }

    @Test
    fun lxstCallNegotiatesProfileAndEnforcesHalfDuplexPttGate() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val tA = RnsTransport(scope = scope)
        val tB = RnsTransport(scope = scope)
        val ifA = MemoryPipeIface("a")
        val ifB = MemoryPipeIface("b")
        ifA.peer = ifB
        ifB.peer = ifA
        tA.registerInterface(ifA)
        tB.registerInterface(ifB)

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val engineA = LxstCallEngine(tA, idA) { true }.apply {
            defaultProfile = LxstCallProfile.MQ
            defaultMode = LxstCallMode.HALF_DUPLEX
        }
        val engineB = LxstCallEngine(tB, idB) { true }

        val receivedOnB = mutableListOf<ByteArray>()
        engineB.onAudioFrameReceived = { _, bytes -> receivedOnB.add(bytes) }

        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = engineB.telephonyDestHash,
                identity = idB,
                onData = {},
                onLinkRequest = { req, ifaceId ->
                    RnsLink.acceptInbound(tB, req, idB, ifaceId) { link ->
                        engineB.attachIncomingLink(link)
                    }
                },
            ),
        )
        tA.pathTable.rememberIdentity(engineB.telephonyDestHash, idB)

        try {
            val dialJob = scope.launch {
                engineA.startOutboundCall(engineB.telephonyDestHash, idB)
            }

            var waitMs = 0
            while (engineB.snapshot.value.state != LxstCallEngine.CallState.INCOMING_RINGING && waitMs < 4_000) {
                delay(50L)
                waitMs += 50
            }
            assertEquals(LxstCallEngine.CallState.INCOMING_RINGING, engineB.snapshot.value.state)

            // Wait for A's PREFERRED_PROFILE + PREFERRED_MODE signalling
            delay(150L)
            assertEquals(LxstCallProfile.MQ, engineB.snapshot.value.activeProfile)
            assertEquals(LxstCallMode.HALF_DUPLEX, engineB.snapshot.value.activeMode)

            assertTrue(engineB.answerIncomingCall())
            delay(200L)
            assertEquals(LxstCallEngine.CallState.ACTIVE, engineA.snapshot.value.state)
            assertEquals(LxstCallEngine.CallState.ACTIVE, engineB.snapshot.value.state)

            // PTT NOT held -> sendAudioFrame is gated (returns false, drops frame)
            assertFalse(engineA.isTransmitAllowed())
            assertFalse(engineA.sendAudioFrame(LxstConstants.CODEC_OPUS, byteArrayOf(1, 2, 3)))
            delay(80L)
            assertEquals(0, receivedOnB.size)

            // PTT held -> sendAudioFrame succeeds and delivers to B
            engineA.setPttTalking(true)
            assertTrue(engineA.isTransmitAllowed())
            assertTrue(engineA.sendAudioFrame(LxstConstants.CODEC_OPUS, byteArrayOf(4, 5, 6)))
            delay(100L)
            assertEquals(1, receivedOnB.size)
            assertArrayEquals(byteArrayOf(4, 5, 6), receivedOnB[0])

            // PTT released -> gated again immediately
            engineA.setPttTalking(false)
            assertFalse(engineA.isTransmitAllowed())
            assertFalse(engineA.sendAudioFrame(LxstConstants.CODEC_OPUS, byteArrayOf(7, 8, 9)))

            // Live quality switch propagates over active link
            engineA.switchProfile(LxstCallProfile.LL)
            delay(100L)
            assertEquals(LxstCallProfile.LL, engineA.snapshot.value.activeProfile)
            assertEquals(LxstCallProfile.LL, engineB.snapshot.value.activeProfile)

            // Switching to FULL_DUPLEX opens TX continuously
            engineA.switchMode(LxstCallMode.FULL_DUPLEX)
            delay(100L)
            assertEquals(LxstCallMode.FULL_DUPLEX, engineB.snapshot.value.activeMode)
            assertTrue(engineA.isTransmitAllowed())
            assertTrue(engineA.sendAudioFrame(LxstConstants.CODEC_OPUS, byteArrayOf(10, 11)))

            engineA.hangup()
            dialJob.cancel()
        } finally {
            tA.shutdown()
            tB.shutdown()
            scope.cancel()
        }
    }
}
