package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class MirroredLinkRequestCallSyncTest {

    private class DualPathInterface(
        override val id: String,
        override val kind: RnsInterface.Kind,
        override val hwMtu: Int,
        private val rxDelayMs: Long = 0L,
    ) : RnsInterface {
        override val name: String = id
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val flow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = flow
        var peer: DualPathInterface? = null

        override suspend fun start() {}
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            val p = peer ?: return true
            if (rxDelayMs > 0L) delay(rxDelayMs)
            p.rxBytes += frame.size
            p.flow.emit(frame.copyOf())
            return true
        }
    }

    @Test
    fun mirroredLanAndTcpLinkRequestNeverOverwritesActiveLinkAndPreservesCallAudioAndPttSync() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val tPhone = RnsTransport(scope = scope)
        val tDesktop = RnsTransport(scope = scope)

        val phoneLan = DualPathInterface("auto_lan_phone", RnsInterface.Kind.AUTO_LAN, hwMtu = 1196, rxDelayMs = 0L)
        val desktopLan = DualPathInterface("auto_lan_desk", RnsInterface.Kind.AUTO_LAN, hwMtu = 1196, rxDelayMs = 0L)
        phoneLan.peer = desktopLan
        desktopLan.peer = phoneLan

        val phoneTcp = DualPathInterface("tcp_phone", RnsInterface.Kind.TCP_CLIENT, hwMtu = 16_384, rxDelayMs = 35L)
        val desktopTcp = DualPathInterface("tcp_desk", RnsInterface.Kind.TCP_CLIENT, hwMtu = 16_384, rxDelayMs = 35L)
        phoneTcp.peer = desktopTcp
        desktopTcp.peer = phoneTcp

        tPhone.registerInterface(phoneLan)
        tPhone.registerInterface(phoneTcp)
        tDesktop.registerInterface(desktopLan)
        tDesktop.registerInterface(desktopTcp)

        val idPhone = RnsIdentity.generate()
        val idDesktop = RnsIdentity.generate()
        val phoneCall = LxstCallEngine(tPhone, idPhone) { true }
        val desktopCall = LxstCallEngine(tDesktop, idDesktop) { true }

        val audioAtDesktop = CopyOnWriteArrayList<ByteArray>()
        val audioAtPhone = CopyOnWriteArrayList<ByteArray>()
        desktopCall.onAudioFrameReceived = { _, b -> audioAtDesktop.add(b) }
        phoneCall.onAudioFrameReceived = { _, b -> audioAtPhone.add(b) }

        tDesktop.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = desktopCall.telephonyDestHash,
                identity = idDesktop,
                onData = {},
                onLinkRequest = { req, ifaceId ->
                    RnsLink.acceptInbound(tDesktop, req, idDesktop, ifaceId) { link ->
                        desktopCall.attachIncomingLink(link)
                    }
                },
            ),
        )
        tPhone.pathTable.rememberIdentity(desktopCall.telephonyDestHash, idDesktop)
        // Cached TCP path triggers mirrored MTU-clamped AUTO_LAN PKT_LINKREQUEST with a different packetHash
        tPhone.pathTable.updatePath(desktopCall.telephonyDestHash, nextHop = null, hops = 2, interfaceId = phoneTcp.id)

        try {
            val dialJob = scope.launch {
                phoneCall.startOutboundCall(desktopCall.telephonyDestHash, idDesktop)
            }
            var wait = 0
            while (desktopCall.snapshot.value.state != LxstCallEngine.CallState.INCOMING_RINGING && wait < 4_000) {
                delay(40L)
                wait += 40
            }
            assertEquals(LxstCallEngine.CallState.INCOMING_RINGING, desktopCall.snapshot.value.state)
            assertTrue(desktopCall.answerIncomingCall())
            // Allow delayed TCP copy of mirrored PKT_LINKREQUEST to arrive and verify it does NOT clobber activeLinks
            delay(250L)
            assertEquals(LxstCallEngine.CallState.ACTIVE, phoneCall.snapshot.value.state)
            assertEquals(LxstCallEngine.CallState.ACTIVE, desktopCall.snapshot.value.state)

            val phoneFrame = byteArrayOf(0xB8.toByte(), 0x11, 0x22, 0x33)
            val desktopFrame = byteArrayOf(0xB8.toByte(), 0x44, 0x55, 0x66)
            assertTrue(phoneCall.sendAudioFrame(LxstConstants.CODEC_OPUS, phoneFrame))
            assertTrue(desktopCall.sendAudioFrame(LxstConstants.CODEC_OPUS, desktopFrame))
            delay(150L)
            assertEquals("Desktop must receive Phone audio despite mirrored TCP LINKREQUEST", 1, audioAtDesktop.size)
            assertArrayEquals(phoneFrame, audioAtDesktop[0])
            assertEquals(1, audioAtPhone.size)
            assertArrayEquals(desktopFrame, audioAtPhone[0])

            // Phone toggles PTT -> Desktop MUST update activeMode automatically; and toggle back to FULL_DUPLEX
            phoneCall.switchMode(LxstCallMode.HALF_DUPLEX)
            delay(150L)
            assertEquals(LxstCallMode.HALF_DUPLEX, desktopCall.snapshot.value.activeMode)

            phoneCall.switchMode(LxstCallMode.FULL_DUPLEX)
            delay(150L)
            assertEquals(LxstCallMode.FULL_DUPLEX, desktopCall.snapshot.value.activeMode)

            phoneCall.hangup()
            dialJob.cancel()
        } finally {
            tPhone.shutdown()
            tDesktop.shutdown()
            scope.cancel()
        }
    }
}
