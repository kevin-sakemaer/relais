package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.desktop.video.DesktopVpxJni
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.video.EncodedVideoFrame
import fr.sakemaer.relais.reticulum.lxst.video.LxstVideoSessionController
import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec
import fr.sakemaer.relais.reticulum.lxst.video.Vp8RtpPacketizer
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DesktopVideoLoopbackCallTest {

    private class MemoryPipe(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val flow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
        override val incomingFrames: Flow<ByteArray> = flow
        var peer: MemoryPipe? = null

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

    @Test
    fun desktopDatabasePersistsCallHistoryHasVideoFlag() {
        val dir = Files.createTempDirectory("relais-desk-vcall-").toFile()
        try {
            val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = dir.absolutePath, osName = "Linux")
            val secrets = DesktopSecretStore(dirs, useOsBackend = false)
            val vault = DesktopVault(dirs, secrets)
            DesktopDatabase(dirs).use { db ->
                val dao = DesktopIdentityNetworkDao(db, vault)
                dao.insertCall("aa".repeat(16), "bb".repeat(16), "Bob", "OUTGOING", 1000L, 42, "HANGUP", true, hasVideo = true)
                dao.insertCall("cc".repeat(16), "dd".repeat(16), "Carol", "INCOMING", 2000L, 12, "HANGUP", true, hasVideo = false)
                val list = dao.listCalls()
                assertEquals(2, list.size)
                assertTrue(list.first { it.contactLabel == "Bob" }.hasVideo)
                assertFalse(list.first { it.contactLabel == "Carol" }.hasVideo)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun loopbackEncryptedVideoCallDeliversRealVp8FrameOverRnsLink() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pA = MemoryPipe("pA")
        val pB = MemoryPipe("pB")
        pA.peer = pB; pB.peer = pA

        val tA = RnsTransport(scope = scope).apply { registerInterface(pA) }
        val tB = RnsTransport(scope = scope).apply { registerInterface(pB) }
        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val engA = LxstCallEngine(tA, idA) { true }
        val engB = LxstCallEngine(tB, idB) { true }

        val wireCtrlA = LxstVideoSessionController({ listOf(VideoCodec.VP8) }, scope = scope)
        val wireCtrlB = LxstVideoSessionController({ listOf(VideoCodec.VP8) }, scope = scope)
        fun wire(eng: LxstCallEngine, ctrl: LxstVideoSessionController) {
            eng.onLinkAttached = { link, inc -> ctrl.onLinkAttached(link, inc) }
            eng.onOutboundRemoteRinging = { link -> ctrl.onOutboundRemoteRinging(link) }
            eng.onLinkDetached = { link -> ctrl.onLinkDetached(link) }
            eng.onChannelMessage = { link, m -> ctrl.handleChannelMessage(link, m) }
            eng.audioFrameSender = { link, wire ->
                if (ctrl.enqueueAudio(wire)) true else link.sendEncrypted(0x00, wire)
            }
            ctrl.onSessionMarkedVideo = { eng.markSessionHadVideo() }
            scope.launch { eng.snapshot.collect { ctrl.onCallStateChanged(it.state) } }
        }
        wire(engA, wireCtrlA)
        wire(engB, wireCtrlB)

        val received = ArrayList<EncodedVideoFrame>()
        wireCtrlB.onRemoteVideoFrame = { received += it }

        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = engB.telephonyDestHash,
                identity = idB,
                onData = {},
                onLinkRequest = { req, iface -> RnsLink.acceptInbound(tB, req, idB, iface) { engB.attachIncomingLink(it) } },
                onPathRequest = { iface -> engB.handleLocalPathRequest(iface) },
            ),
        )
        delay(100)
        engB.announceTelephony()
        delay(150)

        wireCtrlA.prepareOutboundCall(wantVideo = true, peerKnownSupportsVideo = true)
        engA.prepareOutboundCall(idB.hexHash)
        engA.startOutboundCall(engB.telephonyDestHash, idB)

        var w = 0
        while (w < 4_000 && !wireCtrlB.snapshot.value.remoteRequestedVideoOnRing) {
            delay(40); w += 40
        }
        assertTrue(
            "Expected remoteRequestedVideoOnRing; engA=${engA.snapshot.value} engB=${engB.snapshot.value} vidA=${wireCtrlA.snapshot.value} vidB=${wireCtrlB.snapshot.value}",
            wireCtrlB.snapshot.value.remoteRequestedVideoOnRing,
        )
        engB.answerIncomingCall()
        wireCtrlB.answerWithVideo(true)
        delay(200)

        val vp8Payload = if (DesktopVpxJni.isAvailable) {
            val enc = DesktopVpxJni.VpxEncoder(160, 120, 15, 150_000)
            try { enc.encodeRgb24(ByteArray(160 * 120 * 3) { 42 }, isBgr = false, pts90k = 0L, forceKey = true)!! } finally { enc.close() }
        } else {
            ByteArray(200) { 0x10 }
        }
        assertTrue(wireCtrlA.sendEncodedVideoFrame(EncodedVideoFrame(VideoCodec.VP8, vp8Payload, 90_000L, Vp8RtpPacketizer.isVp8KeyFrame(vp8Payload))))
        delay(250)
        assertEquals(1, received.size)
        assertEquals(VideoCodec.VP8, received[0].codec)

        engA.hangup()
        scope.cancel()
    }
}
