package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.AutoInterfaceCodec
import fr.sakemaer.relais.reticulum.interfaces.AutoInterfaceIpv4Lan
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.rns.PathTable
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsStampConfig
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class DirectLanRoutingPriorityTest {

    private class BridgedInterface(
        override val id: String,
        override val kind: RnsInterface.Kind,
        private val latencyMs: Long = 0L,
    ) : RnsInterface {
        override val name: String = id
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        lateinit var peer: BridgedInterface

        override suspend fun start() = Unit
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            if (latencyMs > 0L) delay(latencyMs)
            txBytes += frame.size
            peer.rxBytes += frame.size
            return peer._incoming.tryEmit(frame.copyOf())
        }
    }

    @Test
    fun pathTableProtectsOneHopDirectLanFromTwoHopTcpOverwrite() {
        val pt = PathTable()
        val dest = RelaisCryptoPrimitives.randomBytes(16)
        val hub = RelaisCryptoPrimitives.randomBytes(16)
        val t0 = 1_000_000L

        assertTrue(pt.updatePath(dest, nextHop = null, hops = 1, interfaceId = "auto_lan", nowMs = t0, preferDirectLocal = true))
        // 90s later (> legacy 60s threshold), a 2-hop TCP relay announce must NOT overwrite the 1-hop LAN path
        assertFalse(pt.updatePath(dest, nextHop = hub, hops = 2, interfaceId = "tcp_hub", nowMs = t0 + 90_000L, preferDirectLocal = false))
        assertEquals("auto_lan", pt.getPath(dest, nowMs = t0 + 90_000L)?.interfaceId)

        // Reverse order: 2-hop TCP path IS immediately replaced by a 1-hop LAN path
        val dest2 = RelaisCryptoPrimitives.randomBytes(16)
        assertTrue(pt.updatePath(dest2, nextHop = hub, hops = 2, interfaceId = "tcp_hub", nowMs = t0, preferDirectLocal = false))
        assertTrue(pt.updatePath(dest2, nextHop = null, hops = 1, interfaceId = "auto_lan", nowMs = t0 + 1_000L, preferDirectLocal = true))
        assertEquals("auto_lan", pt.getPath(dest2, nowMs = t0 + 1_000L)?.interfaceId)
        assertEquals(1, pt.getPath(dest2, nowMs = t0 + 1_000L)?.hops)

        // Equal hops non-local (e.g. TCP 1-hop -> LAN 1-hop) prefers AUTO_LAN
        val dest3 = RelaisCryptoPrimitives.randomBytes(16)
        assertTrue(pt.updatePath(dest3, nextHop = null, hops = 1, interfaceId = "tcp_hub", nowMs = t0, preferDirectLocal = false))
        assertTrue(pt.updatePath(dest3, nextHop = null, hops = 1, interfaceId = "auto_lan", nowMs = t0 + 1_000L, preferDirectLocal = true))
        assertEquals("auto_lan", pt.getPath(dest3, nowMs = t0 + 1_000L)?.interfaceId)

        // After SHORTER_PATH_HOLD_MS (> 15 min) with no refresh, fallback route is allowed again
        assertTrue(
            pt.updatePath(
                dest,
                nextHop = hub,
                hops = 2,
                interfaceId = "tcp_hub",
                nowMs = t0 + PathTable.SHORTER_PATH_HOLD_MS + 1L,
                preferDirectLocal = false,
            ),
        )
        assertEquals("tcp_hub", pt.getPath(dest, nowMs = t0 + PathTable.SHORTER_PATH_HOLD_MS + 2L)?.interfaceId)
    }

    @Test
    fun duplicateAnnounceOnShorterAutoLanUpgradesPathTableWithoutDuplicateEvent() = runBlocking {
        val tAlice = RnsTransport()
        val lanIf = BridgedInterface("auto_lan", RnsInterface.Kind.AUTO_LAN)
        val tcpIf = BridgedInterface("tcp_hub", RnsInterface.Kind.TCP_CLIENT)
        lanIf.peer = lanIf
        tcpIf.peer = tcpIf
        tAlice.registerInterface(lanIf)
        tAlice.registerInterface(tcpIf)

        val announceCount = AtomicInteger(0)
        val bobId = RnsIdentity.generate()
        val hubId = RelaisCryptoPrimitives.randomBytes(16)
        val rawAnnounce = RnsDestination.buildAnnouncePacket(bobId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val relayedRaw = rawAnnounce.copy(
            headerType = RnsConstants.HEADER_2,
            propagationType = RnsConstants.PROPAGATION_TRANSPORT,
            transportId = hubId,
            hops = 1,
        ).pack()
        val directRaw = rawAnnounce.pack()

        val firstEvt = async(start = CoroutineStart.UNDISPATCHED) {
            tAlice.announces.first().also { announceCount.incrementAndGet() }
        }
        tAlice.handleRawInbound(relayedRaw, "tcp_hub")
        withTimeout(2_000L) { firstEvt.await() }
        val bobDest = RnsDestination.destinationHash(bobId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        assertEquals("tcp_hub", tAlice.pathTable.getPath(bobDest)?.interfaceId)
        assertEquals(2, tAlice.pathTable.getPath(bobDest)?.hops)

        // Same announce hash arrives directly over auto_lan (1 hop) -> upgrades PathTable to auto_lan
        tAlice.handleRawInbound(directRaw, "auto_lan")
        val upgraded = tAlice.pathTable.getPath(bobDest)
        assertNotNull(upgraded)
        assertEquals("auto_lan", upgraded!!.interfaceId)
        assertEquals(1, upgraded.hops)
        assertTrue(upgraded.isDirectLocal)
        assertEquals(1, announceCount.get())

        tAlice.shutdown()
    }

    @Test
    fun linkRequestMirrorsToAutoLanSoDirectWifiWinsOverCachedTcpRelay() = runBlocking {
        val tAlice = RnsTransport()
        val tBob = RnsTransport()
        val aLan = BridgedInterface("auto_lan", RnsInterface.Kind.AUTO_LAN, latencyMs = 0L)
        val bLan = BridgedInterface("auto_lan", RnsInterface.Kind.AUTO_LAN, latencyMs = 0L)
        aLan.peer = bLan
        bLan.peer = aLan
        val aTcp = BridgedInterface("tcp_hub", RnsInterface.Kind.TCP_CLIENT, latencyMs = 150L)
        val bTcp = BridgedInterface("tcp_hub", RnsInterface.Kind.TCP_CLIENT, latencyMs = 150L)
        aTcp.peer = bTcp
        bTcp.peer = aTcp

        tAlice.registerInterface(aLan)
        tAlice.registerInterface(aTcp)
        tBob.registerInterface(bLan)
        tBob.registerInterface(bTcp)

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val routerA = LxmfRouter(tAlice, idA, "Alice").apply { start() }
        val routerB = LxmfRouter(tBob, idB, "Bob").apply { start() }

        // Pre-seed a stale 2-hop TCP path on Alice even though both phones are on the same Wi-Fi LAN
        val hubId = RelaisCryptoPrimitives.randomBytes(16)
        tAlice.pathTable.updatePath(routerB.deliveryDestHash, nextHop = hubId, hops = 2, interfaceId = "tcp_hub", preferDirectLocal = false)
        tAlice.pathTable.rememberIdentity(routerB.deliveryDestHash, idB)

        val link = RnsLink.createOutbound(tAlice, routerB.deliveryDestHash, idB)
        assertTrue(link.establish(timeoutMs = 5_000L))
        assertEquals("auto_lan", link.currentAttachedInterfaceId)
        val upgradedPath = tAlice.pathTable.getPath(routerB.deliveryDestHash)
        assertNotNull(upgradedPath)
        assertEquals("auto_lan", upgradedPath!!.interfaceId)
        assertEquals(1, upgradedPath.hops)

        link.close()
        routerA.stop()
        routerB.stop()
        tAlice.shutdown()
        tBob.shutdown()
    }

    @Test
    fun localPathRequestOnLanTriggersDirectAnnounceResponse() = runBlocking {
        val tAlice = RnsTransport()
        val tBob = RnsTransport()
        val aLan = BridgedInterface("auto_lan", RnsInterface.Kind.AUTO_LAN)
        val bLan = BridgedInterface("auto_lan", RnsInterface.Kind.AUTO_LAN)
        aLan.peer = bLan
        bLan.peer = aLan
        tAlice.registerInterface(aLan)
        tBob.registerInterface(bLan)

        val idB = RnsIdentity.generate()
        val routerB = LxmfRouter(tBob, idB, "Bob").apply { start() }
        val annWait = async(start = CoroutineStart.UNDISPATCHED) { tAlice.announces.first() }
        tAlice.requestPath(routerB.deliveryDestHash)

        val evt = withTimeout(3_000L) { annWait.await() }
        assertEquals("auto_lan", evt.interfaceId)
        assertArrayEquals(routerB.deliveryDestHash, evt.announce.destinationHash)
        assertEquals("auto_lan", tAlice.pathTable.getPath(routerB.deliveryDestHash)?.interfaceId)

        routerB.stop()
        tAlice.shutdown()
        tBob.shutdown()
    }

    @Test
    fun ipv4DiscoveryTokenCodecValidatesAndRejectsMismatches() {
        val tok = AutoInterfaceCodec.computeIpv4DiscoveryToken("reticulum", "192.168.1.98")
        assertTrue(AutoInterfaceCodec.verifyIpv4DiscoveryToken("reticulum", "192.168.1.98", tok))
        assertFalse(AutoInterfaceCodec.verifyIpv4DiscoveryToken("reticulum", "192.168.1.99", tok))
        assertFalse(AutoInterfaceCodec.verifyIpv4DiscoveryToken("other", "192.168.1.98", tok))
        assertFalse(AutoInterfaceCodec.verifyIpv4DiscoveryToken("reticulum", "192.168.1.98", ByteArray(16)))
    }

    @Test
    fun pathTableOnPathUpdatedFiresOnlyOnAcceptedChangesAndExpirations() {
        val pt = PathTable(defaultPathTtlMs = 5_000L)
        val events = ArrayList<Pair<String, PathTable.PathEntry?>>()
        pt.onPathUpdated = { hex, entry -> events.add(hex to entry) }

        val dest = RelaisCryptoPrimitives.randomBytes(16)
        val hex = RelaisCryptoPrimitives.toHexLower(dest)
        val hub = RelaisCryptoPrimitives.randomBytes(16)
        val t0 = 10_000L

        // Initial direct LAN update fires
        assertTrue(pt.updatePath(dest, nextHop = null, hops = 1, interfaceId = "auto_lan", nowMs = t0, preferDirectLocal = true))
        assertEquals(1, events.size)
        assertEquals("auto_lan", events[0].second?.interfaceId)
        assertEquals(hex, events[0].first)

        // Rejected slower 2-hop TCP overwrite does NOT fire
        assertFalse(pt.updatePath(dest, nextHop = hub, hops = 2, interfaceId = "tcp_hub", nowMs = t0 + 1_000L, preferDirectLocal = false))
        assertEquals(1, events.size)

        // Direct invalidation fires with null
        assertNotNull(pt.invalidatePath(dest))
        assertEquals(2, events.size)
        assertEquals(null, events[1].second)

        // Expired getPath fires with null
        assertTrue(pt.updatePath(dest, nextHop = hub, hops = 2, interfaceId = "tcp_hub", nowMs = t0 + 2_000L, preferDirectLocal = false))
        assertEquals(3, events.size)
        assertEquals(null, pt.getPath(dest, nowMs = t0 + 8_000L))
        assertEquals(4, events.size)
        assertEquals(null, events[3].second)

        val t = RnsTransport()
        val lanIf = BridgedInterface("auto_lan", RnsInterface.Kind.AUTO_LAN)
        lanIf.peer = lanIf
        t.registerInterface(lanIf)
        assertEquals(RnsInterface.Kind.AUTO_LAN, t.getInterfaceKind("auto_lan"))
        assertEquals(null, t.getInterfaceKind("unknown_iface"))
        t.shutdown()
    }

    @Test
    fun linuxWifiPrefixesAreEligibleAndVirtualBridgesAreIgnored() {
        for (name in listOf("wlp2s0", "wlo1", "wlx001122334455", "wlan0", "br0")) {
            assertTrue("Expected LAN interface '$name' to be eligible", AutoInterfaceCodec.isEligibleLanInterfaceName(name))
        }
        for (ignored in listOf("virbr0", "docker0", "veth1a2b", "br-1234abcd")) {
            assertFalse("Expected virtual bridge '$ignored' to be ignored", AutoInterfaceCodec.isEligibleLanInterfaceName(ignored))
        }
    }

    @Test
    fun autoInterfaceRebindPolicyKeepsIpv4AliveWhenIpv6BindFailed() {
        assertFalse(
            AutoInterfaceCodec.shouldRebindOnInterfaceChange(
                boundV6Name = null, boundV6Ip = null,
                curV6Name = "wlp2s0", curV6Ip = "fe80::1",
                retryV6OnAppear = false,
                boundV4Name = "wlp2s0", boundV4Ip = "192.168.1.10",
                curV4Name = "wlp2s0", curV4Ip = "192.168.1.10",
                retryV4OnAppear = false,
            ),
        )
        assertTrue(
            AutoInterfaceCodec.shouldRebindOnInterfaceChange(
                boundV6Name = null, boundV6Ip = null,
                curV6Name = "wlp2s0", curV6Ip = "fe80::1",
                retryV6OnAppear = true,
                boundV4Name = "wlp2s0", boundV4Ip = "192.168.1.10",
                curV4Name = "wlp2s0", curV4Ip = "192.168.1.10",
                retryV4OnAppear = false,
            ),
        )
        assertTrue(
            AutoInterfaceCodec.shouldRebindOnInterfaceChange(
                boundV6Name = null, boundV6Ip = null,
                curV6Name = null, curV6Ip = null,
                retryV6OnAppear = false,
                boundV4Name = "wlp2s0", boundV4Ip = "192.168.1.10",
                curV4Name = "wlp2s0", curV4Ip = "192.168.1.25",
                retryV4OnAppear = false,
            ),
        )
        assertTrue(
            AutoInterfaceCodec.shouldRebindOnInterfaceChange(
                boundV6Name = null, boundV6Ip = null,
                curV6Name = null, curV6Ip = null,
                retryV6OnAppear = false,
                boundV4Name = "wlp2s0", boundV4Ip = "192.168.1.10",
                curV4Name = null, curV4Ip = null,
                retryV4OnAppear = false,
            ),
        )
    }

    @Test
    fun ipv4LanReceivesFramesWhenIsBoundWithoutExternalOnlineFlag() = runBlocking {
        val discPort = DatagramSocket(0).use { it.localPort }
        val dataPort = DatagramSocket(0).use { it.localPort }
        val loAddr = InetAddress.getByName("127.0.0.1") as Inet4Address
        val loIf = NetworkInterface.getByInetAddress(loAddr)
        val ipv4Lan = AutoInterfaceIpv4Lan(groupId = "reticulum", discoveryPort = discPort, dataPort = dataPort)
        val running = AtomicBoolean(true)
        val online = AtomicBoolean(false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val received = CompletableDeferred<ByteArray>()
        try {
            val bound = ipv4Lan.bindAndLaunch(
                endpoint = AutoInterfaceIpv4Lan.BoundV4Endpoint(loIf, loAddr, loAddr),
                scope = scope,
                socketBinder = null,
                isRunning = { running.get() && ipv4Lan.isBound && !online.get() },
                onInboundFrame = { frame -> received.complete(frame) },
                onPeerDiscovered = {},
            )
            assertTrue(bound)
            delay(50L)
            val payload = "relais-v4-frame".toByteArray(Charsets.UTF_8)
            DatagramSocket().use { sender ->
                sender.send(DatagramPacket(payload, payload.size, loAddr, dataPort))
            }
            val got = withTimeout(2_000L) { received.await() }
            assertArrayEquals(payload, got)
        } finally {
            running.set(false)
            ipv4Lan.teardown()
            scope.cancel()
        }
    }

    @Test
    fun stampedAnnounceAbortsInsteadOfSendingUnstampedWhenStampUnavailable() = runBlocking {
        val t = RnsTransport(
            stampConfig = RnsStampConfig(stampDestinations = true, destinationTargetValue = 40.0),
            destinationStampTimeoutMs = 50L,
        )
        val wire = BridgedInterface("tcp_hub", RnsInterface.Kind.TCP_CLIENT)
        val sink = BridgedInterface("sink", RnsInterface.Kind.TCP_CLIENT)
        wire.peer = sink
        sink.peer = wire
        t.registerInterface(wire)

        val id = RnsIdentity.generate()
        val router = LxmfRouter(t, id, "Alice")
        val callEngine = LxstCallEngine(t, id) { true }
        try {
            assertFalse(router.announce())
            assertFalse(callEngine.announceTelephony())
            assertEquals(0L, wire.txBytes)
        } finally {
            router.stop()
            t.shutdown()
        }
    }

    @Test
    fun cachedPathDirectLinkTimeoutScalesWithHopCount() = runBlocking {
        val t = RnsTransport()
        val router = LxmfRouter(t, RnsIdentity.generate(), "Alice")
        try {
            assertEquals(5_000L, router.cachedPathDirectLinkTimeoutMs(1, 10_000L))
            assertEquals(5_000L, router.cachedPathDirectLinkTimeoutMs(2, 10_000L))
            assertEquals(8_000L, router.cachedPathDirectLinkTimeoutMs(4, 10_000L))
            assertEquals(10_000L, router.cachedPathDirectLinkTimeoutMs(9, 10_000L))
            assertEquals(18_000L, router.cachedPathDirectLinkTimeoutMs(9, 20_000L))
        } finally {
            router.stop()
            t.shutdown()
        }
    }
}
