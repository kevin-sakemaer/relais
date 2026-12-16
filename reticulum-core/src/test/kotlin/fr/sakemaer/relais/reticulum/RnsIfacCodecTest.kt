package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.interfaces.HdlcFramer
import fr.sakemaer.relais.reticulum.interfaces.RnsIfacCodec
import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

class RnsIfacCodecTest {

    @Test
    fun matchesOfficialRns162GoldenVectors() {
        val raw = RelaisCryptoPrimitives.hexToBytes("0001aabbccddeeff001122334455667788990068656c6c6f")

        // 1. Both network_name and passphrase
        val bothCodec = RnsIfacCodec.fromCredentials("SAKEMAER", "test-secret-key")
        assertNotNull(bothCodec)
        val expectedBoth = RelaisCryptoPrimitives.hexToBytes(
            "d192c968f66348fecb296046b14e2e30250e9d277741355b5be2288c13b1f67162ff2eb2830e0056",
        )
        val maskedBoth = bothCodec!!.maskOutgoing(raw)
        assertArrayEquals(expectedBoth, maskedBoth)
        assertArrayEquals(raw, bothCodec.unmaskAndVerifyIncoming(expectedBoth))

        // 2. network_name only
        val netOnlyCodec = RnsIfacCodec.fromCredentials("SAKEMAER", null)
        assertNotNull(netOnlyCodec)
        val expectedNetOnly = RelaisCryptoPrimitives.hexToBytes(
            "e8bec84a3089347aa3db2c8109b153be7e076b8e45b22172a2a784bb88ba6fc16d2e41aeba3ee305",
        )
        assertArrayEquals(expectedNetOnly, netOnlyCodec!!.maskOutgoing(raw))
        assertArrayEquals(raw, netOnlyCodec.unmaskAndVerifyIncoming(expectedNetOnly))

        // 3. passphrase only
        val passOnlyCodec = RnsIfacCodec.fromCredentials("  ", "only-pass")
        assertNotNull(passOnlyCodec)
        val expectedPassOnly = RelaisCryptoPrimitives.hexToBytes(
            "d73460d98ef99d252274478e1bea57747a0ed2b9744612e5a2a58daa772fd0921fd4faee3273a773",
        )
        assertArrayEquals(expectedPassOnly, passOnlyCodec!!.maskOutgoing(raw))
        assertArrayEquals(raw, passOnlyCodec.unmaskAndVerifyIncoming(expectedPassOnly))

        // 4. 16 KB Link MTU (> 8160-byte RFC HKDF cap) matches Python RNS 1.6.2
        val mtu16kCodec = RnsIfacCodec.fromCredentials("SAKEMAER", "k")!!
        val mtu16kRaw = ByteArray(RnsConstants.MAX_LINK_MTU) { (it and 0xFF).toByte() }.apply {
            this[0] = (this[0].toInt() and 0x7F).toByte()
        }
        val mtu16kMasked = mtu16kCodec.maskOutgoing(mtu16kRaw)
        assertArrayEquals(
            RelaisCryptoPrimitives.hexToBytes("eae849e0bb7afe74d0055004b382794a988fa06ffc5016991c8cf9c9c2bc4d83"),
            RelaisCryptoPrimitives.sha256(mtu16kMasked),
        )
        assertArrayEquals(mtu16kRaw, mtu16kCodec.unmaskAndVerifyIncoming(mtu16kMasked))
    }

    @Test
    fun rejectsBlankCredentialsTamperedFramesAndWrongPassphrase() {
        assertNull(RnsIfacCodec.fromCredentials(null, null))
        assertNull(RnsIfacCodec.fromCredentials("   ", ""))

        val codec = RnsIfacCodec.fromCredentials("TEST_MESH", "right-pass")!!
        val wrongCodec = RnsIfacCodec.fromCredentials("TEST_MESH", "wrong-pass")!!
        val raw = RelaisCryptoPrimitives.hexToBytes("0001aabbccddeeff001122334455667788990068656c6c6f")
        val masked = codec.maskOutgoing(raw)

        // Wrong credentials fail verification
        assertNull(wrongCodec.unmaskAndVerifyIncoming(masked))

        // Tampered payload fails verification
        val tamperedPayload = masked.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 0x01).toByte() }
        assertNull(codec.unmaskAndVerifyIncoming(tamperedPayload))

        // Tampered IFAC tag fails verification
        val tamperedTag = masked.copyOf().apply { this[2] = (this[2].toInt() xor 0x80).toByte() }
        assertNull(codec.unmaskAndVerifyIncoming(tamperedTag))

        // Cleared IFAC bit fails verification
        val noFlag = masked.copyOf().apply { this[0] = (this[0].toInt() and 0x7F).toByte() }
        assertNull(codec.unmaskAndVerifyIncoming(noFlag))

        // Too short frame fails verification
        assertNull(codec.unmaskAndVerifyIncoming(ByteArray(2 + codec.ifacSize)))
    }

    @Test
    fun fullMtuRoundTripAndTcpClientLoopbackWithIfac() = runBlocking {
        val codec = RnsIfacCodec.fromCredentials("TEST_MESH", "loopback-pass")!!
        val fullMtuRaw = ByteArray(RnsConstants.MAX_PACKET_SIZE) { (it and 0xFF).toByte() }
        fullMtuRaw[0] = (fullMtuRaw[0].toInt() and 0x7F).toByte()
        val fullMtuMasked = codec.maskOutgoing(fullMtuRaw)
        assertArrayEquals(fullMtuRaw, codec.unmaskAndVerifyIncoming(fullMtuMasked))

        val server = ServerSocket(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val client = TcpClientInterface(
            id = "test_ifac",
            name = "Test IFAC",
            host = "127.0.0.1",
            port = server.localPort,
            ifacNetName = "TEST_MESH",
            ifacPassphrase = "loopback-pass",
            scope = scope,
            initialBackoffMs = 50L,
        )

        try {
            val serverJob = launch(Dispatchers.IO) {
                val sock = server.accept()
                sock.use { s ->
                    val input = s.getInputStream()
                    val out = s.getOutputStream()
                    val decoder = HdlcFramer.StreamDecoder(RnsConstants.MAX_PACKET_SIZE + codec.ifacSize)
                    val buf = ByteArray(65536)
                    var captured: ByteArray? = null
                    while (captured == null) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        captured = decoder.feed(buf, 0, n).firstOrNull()
                    }
                    assertNotNull(captured)
                    val unmasked = codec.unmaskAndVerifyIncoming(captured!!)
                    assertArrayEquals(fullMtuRaw, unmasked)

                    // Send an unmasked/invalid packet first (must be dropped by client), then a valid IFAC packet
                    out.write(HdlcFramer.frame(fullMtuRaw))
                    out.write(HdlcFramer.frame(codec.maskOutgoing(fullMtuRaw)))
                    out.flush()
                }
            }

            client.start()
            withTimeout(5_000) {
                while (!client.isOnline) kotlinx.coroutines.delay(20)
            }
            val waitRx = async(start = CoroutineStart.UNDISPATCHED) { client.incomingFrames.first() }
            assertTrue(client.sendFrame(fullMtuRaw))
            val received = withTimeout(5_000) {
                waitRx.await()
            }
            assertArrayEquals(fullMtuRaw, received)
            serverJob.join()
        } finally {
            client.stop()
            scope.cancel()
            server.close()
        }
    }

    @Test
    fun reportsIfacMismatchWarningUntilValidFrameAndReportsRefusedError() = runBlocking {
        val rightCodec = RnsIfacCodec.fromCredentials("MESH_A", "right-pass")!!
        val raw = RelaisCryptoPrimitives.hexToBytes("0001aabbccddeeff001122334455667788990068656c6c6f")
        val server = ServerSocket(0)
        val port = server.localPort
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val statusChanges = java.util.concurrent.CopyOnWriteArrayList<String>()

        val client = TcpClientInterface(
            id = "tcp_warn",
            name = "Warn Test",
            host = " 127.0.0.1 ",
            port = port,
            ifacNetName = " MESH_A ",
            ifacPassphrase = " wrong-pass ",
            scope = scope,
            initialBackoffMs = 50L,
            onStatusChanged = { statusChanges += it },
        )
        try {
            val serverJob = launch(Dispatchers.IO) {
                server.accept().use { s ->
                    val out = s.getOutputStream()
                    // Server sends packets sealed with rightCodec; client has wrong-pass -> rejected!
                    out.write(HdlcFramer.frame(rightCodec.maskOutgoing(raw)))
                    out.write(HdlcFramer.frame(rightCodec.maskOutgoing(raw)))
                    out.flush()
                    kotlinx.coroutines.delay(500L)
                }
            }
            client.start()
            withTimeout(5_000) {
                while (client.statusWarning() != TcpClientInterface.WARNING_IFAC_MISMATCH) kotlinx.coroutines.delay(20)
            }
            assertTrue(client.isOnline)
            assertTrue(statusChanges.contains("tcp_warn"))
            serverJob.join()
        } finally {
            client.stop()
            scope.cancel()
            server.close()
        }

        val closedPort = ServerSocket(0).use { it.localPort }
        val errScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val errClient = TcpClientInterface(
            id = "tcp_err",
            name = "Err",
            host = "127.0.0.1",
            port = closedPort,
            scope = errScope,
            initialBackoffMs = 500L,
        )
        try {
            errClient.start()
            withTimeout(5_000) {
                while (errClient.lastError == null) kotlinx.coroutines.delay(20)
            }
            assertTrue(!errClient.isOnline)
            assertNotNull(errClient.statusWarning())
        } finally {
            errClient.stop()
            errScope.cancel()
        }
    }
}
