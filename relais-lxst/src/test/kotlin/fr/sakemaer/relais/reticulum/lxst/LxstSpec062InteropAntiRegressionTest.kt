package fr.sakemaer.relais.reticulum.lxst

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Anti-regression tests for LXST 0.6.2 profile fallback, telephony PATH_RESPONSE,
 * and dialer stale-path retry behavior.
 */
class LxstSpec062InteropAntiRegressionTest {

    private class CapturingInterface(
        override val id: String,
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT,
    ) : RnsInterface {
        override val name: String = id
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        val sentPackets = CopyOnWriteArrayList<RnsPacket>()

        override suspend fun start() { isOnline = true }
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            RnsPacket.unpack(frame)?.let { sentPackets += it }
            return true
        }
    }

    @Test
    fun lxst062StreamProfilesFallbackAndTelephonyPathResponse() = runBlocking {
        assertEquals(LxstCallProfile.SHQ, LxstCallProfile.fallbackForUnsupportedId(LxstConstants.PROFILE_STREAM_BALANCED))
        assertEquals(LxstCallProfile.SHQ, LxstCallProfile.fallbackForUnsupportedId(LxstConstants.PROFILE_STREAM_HIGH))
        assertEquals(LxstCallProfile.LL, LxstCallProfile.fallbackForUnsupportedId(LxstConstants.PROFILE_LATENCY_ULTRA_LOW))

        val transport = RnsTransport()
        val captureIf = CapturingInterface("tcp_voice")
        transport.registerInterface(captureIf)
        val id = RnsIdentity.generate()
        val engine = LxstCallEngine(transport, id) { true }
        transport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = engine.telephonyDestHash,
                identity = id,
                onData = {},
                onPathRequest = { ifaceId -> engine.handleLocalPathRequest(ifaceId) },
            ),
        )

        val tag = RelaisCryptoPrimitives.randomBytes(16)
        val reqData = engine.telephonyDestHash + tag
        val reqPkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_PLAIN,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = RnsTransport.PATH_REQUEST_DEST_HASH,
            context = RnsConstants.CONTEXT_NONE,
            data = reqData,
        ).pack()
        transport.handleRawInbound(reqPkt, captureIf.id)
        withTimeout(2_000L) {
            while (captureIf.sentPackets.isEmpty()) kotlinx.coroutines.delay(20L)
        }
        val ann = captureIf.sentPackets.firstOrNull { it.packetType == RnsConstants.PKT_ANNOUNCE }
        assertNotNull(ann)
        assertEquals(RnsConstants.CONTEXT_PATH_RESPONSE, ann!!.context)

        // Cached path failure on dialer must invalidate path, issue PATH_REQUEST, and retry LINKREQUEST
        val peerId = RnsIdentity.generate()
        val peerTelephony = RnsDestination.destinationHash(peerId, LxstConstants.APP_NAME, LxstConstants.ASPECT_TELEPHONY)
        transport.pathTable.rememberIdentity(peerTelephony, peerId)
        transport.pathTable.updatePath(peerTelephony, nextHop = RelaisCryptoPrimitives.randomBytes(16), hops = 2, interfaceId = captureIf.id)
        captureIf.sentPackets.clear()

        engine.startOutboundCall(peerTelephony, peerId, establishTimeoutMs = 300L)
        val pathReqIssued = captureIf.sentPackets.any {
            it.destinationType == RnsConstants.DEST_PLAIN &&
                it.destinationHash.contentEquals(RnsTransport.PATH_REQUEST_DEST_HASH)
        }
        val linkReqCount = captureIf.sentPackets.count { it.packetType == RnsConstants.PKT_LINKREQUEST }
        assertTrue("Dialer must request path after cached link failure", pathReqIssued)
        assertEquals("Dialer must attempt initial + retry LINKREQUEST", 2, linkReqCount)
        transport.shutdown()
    }
}
