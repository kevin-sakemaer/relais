package fr.sakemaer.relais.reticulum.lxst.video

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxstVideoNegotiationAndInteropTest {

    private class MemoryPipeIface(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val flow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
        override val incomingFrames: Flow<ByteArray> = flow
        var peer: MemoryPipeIface? = null

        override suspend fun start() {}
        override suspend fun stop() { isOnline = false }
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

    private fun attachVideo(
        engine: LxstCallEngine,
        codecs: List<VideoCodec>,
        scope: CoroutineScope,
    ): LxstVideoSessionController {
        val ctrl = LxstVideoSessionController(localCodecsProvider = { codecs }, scope = scope)
        engine.onLinkAttached = { link, incoming -> ctrl.onLinkAttached(link, incoming) }
        engine.onOutboundRemoteRinging = { link -> ctrl.onOutboundRemoteRinging(link) }
        engine.onLinkDetached = { link -> ctrl.onLinkDetached(link) }
        engine.onChannelMessage = { link, msg -> ctrl.handleChannelMessage(link, msg) }
        engine.audioFrameSender = { link, wire ->
            if (ctrl.enqueueAudio(wire)) true else link.sendEncrypted(0x00, wire)
        }
        ctrl.onSessionMarkedVideo = { engine.markSessionHadVideo() }
        scope.launch {
            engine.snapshot.collect { snap -> ctrl.onCallStateChanged(snap.state) }
        }
        return ctrl
    }

    @Test
    fun bidirectionalVideoNegotiatesH264ForAndroidAndTogglesLive() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pipeA = MemoryPipeIface("pipeA")
        val pipeB = MemoryPipeIface("pipeB")
        pipeA.peer = pipeB
        pipeB.peer = pipeA

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val tA = RnsTransport(scope = scope).apply { registerInterface(pipeA) }
        val tB = RnsTransport(scope = scope).apply { registerInterface(pipeB) }

        val engA = LxstCallEngine(tA, idA) { true }
        val engB = LxstCallEngine(tB, idB) { true }
        val vidA = attachVideo(engA, listOf(VideoCodec.H264, VideoCodec.VP8), scope)
        val vidB = attachVideo(engB, listOf(VideoCodec.H264, VideoCodec.VP8), scope)

        val rxFramesOnB = ArrayList<EncodedVideoFrame>()
        val rxAudioOnB = ArrayList<ByteArray>()
        var pliTriggeredOnA = false
        vidB.onRemoteVideoFrame = { rxFramesOnB += it }
        vidA.onLocalKeyframeRequested = { pliTriggeredOnA = true }
        engB.onAudioFrameReceived = { _, bytes -> rxAudioOnB += bytes }

        var completedCallOnA: fr.sakemaer.relais.reticulum.lxst.LxstCompletedCall? = null
        engA.onCallCompleted = { completedCallOnA = it }

        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = engB.telephonyDestHash,
                identity = idB,
                onData = {},
                onLinkRequest = { req, iface ->
                    RnsLink.acceptInbound(tB, req, idB, iface) { link -> engB.attachIncomingLink(link) }
                },
                onPathRequest = { iface -> engB.handleLocalPathRequest(iface) },
            ),
        )
        engB.announceTelephony()
        delay(120)

        vidA.prepareOutboundCall(wantVideo = true, peerKnownSupportsVideo = true)
        engA.prepareOutboundCall(idB.hexHash)
        engA.startOutboundCall(engB.telephonyDestHash, idB)

        // Wait for incoming ring + VIDEO_OFFER on B
        var waited = 0
        while (waited < 4_000 && !vidB.snapshot.value.remoteRequestedVideoOnRing) {
            delay(40)
            waited += 40
        }
        assertTrue("Callee must see incoming video request while ringing", vidB.snapshot.value.remoteRequestedVideoOnRing)
        assertEquals(VideoCodec.H264, vidB.snapshot.value.negotiatedCodec)
        // Privacy guarantee: zero video frames transmitted before answer
        assertTrue(rxFramesOnB.isEmpty())

        // Answer video on B
        engB.answerIncomingCall()
        vidB.answerWithVideo(withVideo = true)
        delay(200)

        assertEquals(LxstCallEngine.CallState.ACTIVE, engA.snapshot.value.state)
        assertEquals(LxstCallEngine.CallState.ACTIVE, engB.snapshot.value.state)
        assertEquals(VideoCodec.H264, vidA.snapshot.value.negotiatedCodec)
        assertTrue(vidA.snapshot.value.remoteVideoEnabled)

        // Send audio + large H.264 IDR frame from A -> B
        val audioPayload = byteArrayOf(0xB8.toByte(), 1, 2, 3, 4)
        assertTrue(engA.sendAudioFrame(LxstConstants.CODEC_OPUS, audioPayload))
        val idr = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1E, 0, 0, 0, 1, 0x68, 0xCE.toByte()) +
            byteArrayOf(0, 0, 0, 1) + ByteArray(2_000) { i -> if (i == 0) 0x65 else (i and 0x7F).toByte() }
        assertTrue(vidA.sendEncodedVideoFrame(EncodedVideoFrame(VideoCodec.H264, idr, 90_000L, isKeyFrame = true)))

        delay(250)
        assertEquals(1, rxAudioOnB.size)
        assertArrayEquals(audioPayload, rxAudioOnB[0])
        assertEquals(1, rxFramesOnB.size)
        assertTrue(rxFramesOnB[0].isKeyFrame)

        // Toggle camera OFF mid-call on A -> B must receive STATE sendingVideo=false
        vidA.setLocalVideoEnabled(false)
        delay(120)
        assertFalse(vidB.snapshot.value.remoteVideoEnabled)
        assertFalse(vidA.sendEncodedVideoFrame(EncodedVideoFrame(VideoCodec.H264, idr, 180_000L, true)))

        // Request keyframe from B -> A triggers PLI callback
        vidB.requestRemoteKeyframe()
        delay(120)
        assertTrue(pliTriggeredOnA)

        engA.hangup("HANGUP")
        delay(150)
        assertNotNull(completedCallOnA)
        assertTrue("Call history must remember video was used", completedCallOnA!!.hasVideo)

        scope.cancel()
    }

    @Test
    fun nonVideoLxstPeerLikeSidebandReceivesZeroVideoRtpPacketsAndKeepsAudioWorking() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pipeA = MemoryPipeIface("pipeA2")
        val pipeB = MemoryPipeIface("pipeB2")
        pipeA.peer = pipeB
        pipeB.peer = pipeA

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val tA = RnsTransport(scope = scope).apply { registerInterface(pipeA) }
        val tB = RnsTransport(scope = scope).apply { registerInterface(pipeB) }

        val engA = LxstCallEngine(tA, idA) { true }
        val engB = LxstCallEngine(tB, idB) { true } // Plain Sideband-style peer: no video controller attached!
        val vidA = attachVideo(engA, listOf(VideoCodec.VP8), scope)

        val channelMsgsOnB = ArrayList<RnsLink.ChannelMessage>()
        val audioOnB = ArrayList<ByteArray>()
        engB.onAudioFrameReceived = { _, b -> audioOnB += b }

        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = engB.telephonyDestHash,
                identity = idB,
                onData = {},
                onLinkRequest = { req, iface ->
                    RnsLink.acceptInbound(tB, req, idB, iface) { link ->
                        engB.attachIncomingLink(link)
                        link.onChannelMessage = { m -> channelMsgsOnB += m }
                    }
                },
                onPathRequest = { iface -> engB.handleLocalPathRequest(iface) },
            ),
        )
        engB.announceTelephony()
        delay(100)

        // Voice-only call to unknown/Sideband peer: zero 0x5210/0x5211 traffic emitted!
        vidA.prepareOutboundCall(wantVideo = false, peerKnownSupportsVideo = false)
        engA.prepareOutboundCall(idB.hexHash)
        engA.startOutboundCall(engB.telephonyDestHash, idB)

        delay(200)
        assertEquals(LxstCallEngine.CallState.INCOMING_RINGING, engB.snapshot.value.state)
        engB.answerIncomingCall()
        delay(200)

        assertEquals(LxstCallEngine.CallState.ACTIVE, engA.snapshot.value.state)
        val opus = byteArrayOf(0xB8.toByte(), 9, 8, 7)
        assertTrue(engA.sendAudioFrame(LxstConstants.CODEC_OPUS, opus))
        // Even if someone tried sending a video frame, negotiatedCodec is null so 0 packets go out!
        assertFalse(vidA.sendEncodedVideoFrame(EncodedVideoFrame(VideoCodec.VP8, ByteArray(100), 90_000L, true)))
        delay(150)

        assertEquals(1, audioOnB.size)
        assertArrayEquals(opus, audioOnB[0])
        assertNull(vidA.snapshot.value.negotiatedCodec)
        assertTrue("Non-video peer must receive zero video channel packets", channelMsgsOnB.isEmpty())

        engA.hangup()
        scope.cancel()
    }

    @Test
    fun staleIdleEmissionAfterPrepareOutboundCallDoesNotWipeVideoOffer() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pipeA = MemoryPipeIface("pipeIdleA")
        val pipeB = MemoryPipeIface("pipeIdleB")
        pipeA.peer = pipeB
        pipeB.peer = pipeA

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val tA = RnsTransport(scope = scope).apply { registerInterface(pipeA) }
        val tB = RnsTransport(scope = scope).apply { registerInterface(pipeB) }

        val engA = LxstCallEngine(tA, idA) { true }
        val engB = LxstCallEngine(tB, idB) { true }
        val vidA = attachVideo(engA, listOf(VideoCodec.VP8), scope)
        val vidB = attachVideo(engB, listOf(VideoCodec.VP8), scope)

        val logs = java.util.Collections.synchronizedList(ArrayList<String>())
        engA.onLog = { logs += "engA: $it" }
        engB.onLog = { logs += "engB: $it" }
        vidA.onLog = { logs += "vidA: $it" }
        vidB.onLog = { logs += "vidB: $it" }

        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = engB.telephonyDestHash,
                identity = idB,
                onData = {},
                onLinkRequest = { req, iface ->
                    RnsLink.acceptInbound(tB, req, idB, iface) { link -> engB.attachIncomingLink(link) }
                },
                onPathRequest = { iface -> engB.handleLocalPathRequest(iface) },
            ),
        )
        delay(80)
        engB.announceTelephony()
        delay(100)

        vidA.prepareOutboundCall(wantVideo = true, peerKnownSupportsVideo = true)
        vidA.onCallStateChanged(LxstCallEngine.CallState.IDLE)
        assertTrue(vidA.snapshot.value.localVideoEnabled)

        engA.prepareOutboundCall(idB.hexHash)
        engA.startOutboundCall(engB.telephonyDestHash, idB)

        var waited = 0
        while (waited < 4_000 && !vidB.snapshot.value.remoteRequestedVideoOnRing) {
            delay(40)
            waited += 40
        }
        assertTrue(
            "Stale IDLE must not wipe VIDEO_OFFER; engA=${engA.snapshot.value} engB=${engB.snapshot.value} vidA=${vidA.snapshot.value} vidB=${vidB.snapshot.value} logs=${logs.joinToString(" | ")}",
            vidB.snapshot.value.remoteRequestedVideoOnRing,
        )

        engB.answerIncomingCall()
        vidB.answerWithVideo(true)
        delay(150)

        // Propagating upright phone rotation (e.g. 270 deg) must reach remote peer
        vidA.updateLocalVideoGeometry(1280, 720, 270)
        delay(120)
        assertEquals(270, vidB.snapshot.value.remoteRotationDeg)
        assertEquals(1280, vidA.snapshot.value.localVideoWidth)
        assertEquals(720, vidA.snapshot.value.localVideoHeight)

        // Keyframe burst of 45 packets must queue completely in PriorityCallTxScheduler without dropping frames
        val hugeKeyFrame = byteArrayOf(0x10.toByte(), 0x00, 0x00, 0x01) + ByteArray(50_000) { (it and 0x7F).toByte() }
        val rtpBurstCount = Vp8RtpPacketizer.packetize(hugeKeyFrame, 1_100).size
        assertTrue("Expected keyframe burst >= 40 packets, got $rtpBurstCount", rtpBurstCount >= 40)
        val rxBig = ArrayList<EncodedVideoFrame>()
        vidB.onRemoteVideoFrame = { rxBig += it }
        assertTrue(vidA.sendEncodedVideoFrame(EncodedVideoFrame(VideoCodec.VP8, hugeKeyFrame, 180_000L, isKeyFrame = true)))
        delay(300)
        assertEquals(1, rxBig.size)
        assertEquals(hugeKeyFrame.size, rxBig[0].data.size)

        engA.hangup()
        scope.cancel()
    }

    @Test
    fun callerVideoWithAudioOnlyAnswerPromotesRemoteVideoAndRecoversFromAudioFallback() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pipeA = MemoryPipeIface("pipeAsymA")
        val pipeB = MemoryPipeIface("pipeAsymB")
        pipeA.peer = pipeB
        pipeB.peer = pipeA

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val tA = RnsTransport(scope = scope).apply { registerInterface(pipeA) }
        val tB = RnsTransport(scope = scope).apply { registerInterface(pipeB) }

        val engA = LxstCallEngine(tA, idA) { true }
        val engB = LxstCallEngine(tB, idB) { true }
        val vidA = attachVideo(engA, listOf(VideoCodec.H264, VideoCodec.VP8), scope)
        val vidB = attachVideo(engB, listOf(VideoCodec.H264, VideoCodec.VP8), scope)

        val rxFramesOnB = ArrayList<EncodedVideoFrame>()
        var localKfRequestedOnA = 0
        vidB.onRemoteVideoFrame = { rxFramesOnB += it }
        vidA.onLocalKeyframeRequested = { localKfRequestedOnA += 1 }

        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = engB.telephonyDestHash,
                identity = idB,
                onData = {},
                onLinkRequest = { req, iface ->
                    RnsLink.acceptInbound(tB, req, idB, iface) { link -> engB.attachIncomingLink(link) }
                },
                onPathRequest = { iface -> engB.handleLocalPathRequest(iface) },
            ),
        )
        engB.announceTelephony()
        delay(100)

        vidA.prepareOutboundCall(wantVideo = true, peerKnownSupportsVideo = true)
        engA.prepareOutboundCall(idB.hexHash)
        engA.startOutboundCall(engB.telephonyDestHash, idB)

        var waited = 0
        while (waited < 4_000 && !vidB.snapshot.value.remoteRequestedVideoOnRing) {
            delay(40)
            waited += 40
        }
        assertTrue(vidB.snapshot.value.remoteRequestedVideoOnRing)

        // Callee answers AUDIO-ONLY while Caller started VIDEO -> Callee still prepares to display Caller's video
        engB.answerIncomingCall()
        vidB.answerWithVideo(withVideo = false)
        assertTrue("Callee must enable remoteVideoEnabled when caller offered video", vidB.snapshot.value.remoteVideoEnabled)
        assertFalse(vidB.snapshot.value.localVideoEnabled)
        delay(200)

        val idr = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1E, 0, 0, 0, 1, 0x68, 0xCE.toByte()) +
            byteArrayOf(0, 0, 0, 1) + ByteArray(1_600) { i -> if (i == 0) 0x65 else (i and 0x7F).toByte() }
        assertTrue(vidA.sendEncodedVideoFrame(EncodedVideoFrame(VideoCodec.H264, idr, 90_000L, isKeyFrame = true)))
        delay(200)
        assertTrue("Callee must receive caller IDR video frame after audio-only answer", rxFramesOnB.isNotEmpty())

        // Temporary audio fallback turns local video off without setting a permanent hard block, then auto-recovers
        val kfBefore = localKfRequestedOnA
        vidA.updateActiveProfile(VideoCallProfile.ECO_240P, blockedReason = "audio_fallback", audioFallback = true)
        assertFalse(vidA.snapshot.value.localVideoEnabled)
        assertTrue(vidA.snapshot.value.isAudioFallbackActive)
        assertEquals("", vidA.snapshot.value.videoBlockedReason)

        vidA.updateActiveProfile(VideoCallProfile.ECO_240P, blockedReason = "", audioFallback = false)
        assertTrue("Local video must auto-resume when temporary congestion clears", vidA.snapshot.value.localVideoEnabled)
        assertFalse(vidA.snapshot.value.isAudioFallbackActive)
        assertTrue("Recovery must request a fresh local IDR keyframe", localKfRequestedOnA > kfBefore)

        engA.hangup()
        scope.cancel()
    }
}
