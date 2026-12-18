package fr.sakemaer.relais.reticulum.interfaces

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * JVM/Android `AutoInterface` implementation over IPv6 link-local multicast (`29716`),
 * unicast discovery (`29717`) and UDP data (`42671`).
 */
class JvmAutoInterface(
    override val id: String = "auto_lan",
    override val name: String = "AutoInterface Wi-Fi LAN",
    val groupId: String = AutoInterfaceCodec.DEFAULT_GROUP_ID,
    val discoveryPort: Int = AutoInterfaceCodec.DEFAULT_DISCOVERY_PORT,
    val dataPort: Int = AutoInterfaceCodec.DEFAULT_DATA_PORT,
    private val preferredInterfaceNames: Set<String> = setOf("wlan0", "eth0", "en0"),
    private val socketBinder: ((DatagramSocket) -> Unit)? = null,
    private val readyToBind: () -> Boolean = { true },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val networkToken: () -> Any? = { null },
    private val onPeerDiscovered: ((String) -> Unit)? = null,
) : RnsInterface {

    override val kind: RnsInterface.Kind = RnsInterface.Kind.AUTO_LAN
    override val bitrateBps: Long = 10_000_000L

    private val running = AtomicBoolean(false)
    private val online = AtomicBoolean(false)
    private val multicastEcho = AtomicBoolean(false)
    private val txCounter = AtomicLong(0L)
    private val rxCounter = AtomicLong(0L)

    override val isOnline: Boolean get() = online.get()
    override val txBytes: Long get() = txCounter.get()
    override val rxBytes: Long get() = rxCounter.get()

    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)
    override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()

    private val peers = ConcurrentHashMap<String, Pair<Inet6Address, Long>>()
    private val lastPeerReverseAnnounceMs = ConcurrentHashMap<String, Long>()
    private val recentFrames = ConcurrentHashMap<String, Long>()
    private val jobs = ArrayList<Job>()
    private var starterJob: Job? = null
    private val networkChangeSignal = Channel<Unit>(Channel.CONFLATED)
    private var mcastSocket: MulticastSocket? = null
    private var unicastDiscoverySocket: DatagramSocket? = null
    private var dataSocket: DatagramSocket? = null
    private val ipv4Lan = AutoInterfaceIpv4Lan(
        groupId = groupId,
        discoveryPort = discoveryPort + 2,
        dataPort = dataPort + 1,
        preferredInterfaceNames = preferredInterfaceNames,
    )

    @Volatile
    private var lastSendErr: String? = null
    @Volatile
    private var boundInterfaceName: String? = null
    @Volatile
    private var boundLocalIp: String? = null
    @Volatile
    private var boundAtMs: Long = 0L

    fun activePeerCount(): Int = maxOf(peers.size, ipv4Lan.activePeerCount())

    fun multicastEchoReceived(): Boolean = multicastEcho.get()

    fun lastSendError(): String? = lastSendErr ?: ipv4Lan.lastSendError

    fun boundElapsedMs(): Long = if (boundAtMs > 0L) (System.currentTimeMillis() - boundAtMs).coerceAtLeast(0L) else 0L

    fun nudge() {
        if (running.get()) {
            networkChangeSignal.trySend(Unit)
        }
    }

    override suspend fun start() {
        if (!running.compareAndSet(false, true)) return
        starterJob = scope.launch {
            while (isActive && running.get()) {
                networkChangeSignal.tryReceive()
                if (!readyToBind()) {
                    withTimeoutOrNull(1_000L) { networkChangeSignal.receive() }
                    continue
                }
                val netIfAndAddr = findActiveIpv6LinkLocal()
                val ipv4Ep = ipv4Lan.findActiveIpv4()
                if (netIfAndAddr == null && ipv4Ep == null) {
                    withTimeoutOrNull(1_000L) { networkChangeSignal.receive() }
                    continue
                }
                val boundToken = networkToken()
                val v6Ok = netIfAndAddr != null && tryBindAndLaunch(netIfAndAddr.first, netIfAndAddr.second)
                val v4Ok = ipv4Ep != null && ipv4Lan.bindAndLaunch(
                    endpoint = ipv4Ep,
                    scope = scope,
                    socketBinder = socketBinder,
                    isRunning = { running.get() && ipv4Lan.isBound },
                    onInboundFrame = { frame -> acceptInboundFrame(frame) },
                    onPeerDiscovered = { peerIp -> onPeerDiscovered?.invoke(peerIp) },
                )
                if (v6Ok || v4Ok) {
                    if (!online.get()) { boundAtMs = System.currentTimeMillis(); online.set(true) }
                    runDiscoveryBeaconLoop(
                        boundNetIf = netIfAndAddr?.first?.takeIf { v6Ok },
                        boundAddr = netIfAndAddr?.second?.takeIf { v6Ok },
                        boundV4 = ipv4Ep?.takeIf { v4Ok },
                        boundToken = boundToken,
                        retryV6OnAppear = !v6Ok && netIfAndAddr == null,
                        retryV4OnAppear = !v4Ok && ipv4Ep == null,
                    )
                }
                teardownBoundSockets()
                if (running.get()) {
                    withTimeoutOrNull(1_000L) { networkChangeSignal.receive() }
                }
            }
        }
    }

    private fun tryBindAndLaunch(netIf: NetworkInterface, localAddr: Inet6Address): Boolean {
        val unicastPort = discoveryPort + 1
        val ds = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                runCatching { receiveBufferSize = 512 * 1024 }
                bind(InetSocketAddress(localAddr, dataPort))
                runCatching { socketBinder?.invoke(this) }
            }
        }.getOrNull()

        val group = InetAddress.getByName(AutoInterfaceCodec.deriveMulticastGroupAddress(groupId))
        val ms = runCatching {
            MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(discoveryPort))
                networkInterface = netIf
                runCatching { socketBinder?.invoke(this) }
                joinGroup(InetSocketAddress(group, discoveryPort), netIf)
            }
        }.getOrNull()

        val uds = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(localAddr, unicastPort))
                runCatching { socketBinder?.invoke(this) }
            }
        }.getOrNull()

        if (ds == null || ms == null || uds == null) {
            runCatching { ds?.close() }
            runCatching { ms?.close() }
            runCatching { uds?.close() }
            return false
        }

        val localIp = AutoInterfaceCodec.normalizeLinkLocalIpv6(localAddr.hostAddress.orEmpty())
        val localToken = AutoInterfaceCodec.computeDiscoveryToken(groupId, localIp)

        dataSocket = ds
        mcastSocket = ms
        unicastDiscoverySocket = uds
        boundInterfaceName = netIf.name
        boundLocalIp = localIp
        boundAtMs = System.currentTimeMillis()
        online.set(true)

        jobs += scope.launch {
            val buf = ByteArray(128)
            while (isActive && running.get()) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    ms.receive(pkt)
                } catch (_: Exception) {
                    break
                }
                handleDiscoveryPacket(pkt, localIp, netIf, localToken, unicastPort)
            }
        }

        jobs += scope.launch {
            val buf = ByteArray(128)
            while (isActive && running.get()) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    uds.receive(pkt)
                } catch (_: Exception) {
                    break
                }
                handleDiscoveryPacket(pkt, localIp, netIf, localToken, unicastPort)
            }
        }

        jobs += scope.launch {
            val buf = ByteArray(4096)
            while (isActive && running.get()) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    ds.receive(pkt)
                } catch (_: Exception) {
                    break
                }
                if (pkt.length <= 0) continue
                acceptInboundFrame(pkt.data.copyOfRange(0, pkt.length))
            }
        }
        return true
    }

    private fun acceptInboundFrame(frame: ByteArray) {
        val hash = RelaisCryptoPrimitives.sha256Hex(frame)
        val now = System.currentTimeMillis()
        if (recentFrames.putIfAbsent(hash, now) == null) {
            rxCounter.addAndGet(frame.size.toLong())
            _incoming.tryEmit(frame)
        }
    }

    private suspend fun runDiscoveryBeaconLoop(
        boundNetIf: NetworkInterface?,
        boundAddr: Inet6Address?,
        boundV4: AutoInterfaceIpv4Lan.BoundV4Endpoint?,
        boundToken: Any?,
        retryV6OnAppear: Boolean,
        retryV4OnAppear: Boolean,
    ) {
        val group = InetAddress.getByName(AutoInterfaceCodec.deriveMulticastGroupAddress(groupId))
        val expectedIp = boundAddr?.hostAddress?.let { AutoInterfaceCodec.normalizeLinkLocalIpv6(it) }.orEmpty()
        val localToken = if (expectedIp.isNotEmpty()) AutoInterfaceCodec.computeDiscoveryToken(groupId, expectedIp) else null
        while (running.get() && online.get()) {
            if (!readyToBind() || networkToken() != boundToken) break
            val curV6 = findActiveIpv6LinkLocal()
            val curV4 = ipv4Lan.findActiveIpv4()
            if (AutoInterfaceCodec.shouldRebindOnInterfaceChange(
                    boundNetIf?.name, expectedIp.ifEmpty { null },
                    curV6?.first?.name, curV6?.second?.hostAddress?.let(AutoInterfaceCodec::normalizeLinkLocalIpv6),
                    retryV6OnAppear,
                    boundV4?.netIf?.name, boundV4?.localAddr?.hostAddress,
                    curV4?.netIf?.name, curV4?.localAddr?.hostAddress,
                    retryV4OnAppear,
                )
            ) break

            val ms = mcastSocket
            if (ms != null && localToken != null) {
                runCatching {
                    val pkt = DatagramPacket(localToken, localToken.size, group, discoveryPort)
                    ms.send(pkt)
                    lastSendErr = null
                }.onFailure { err ->
                    lastSendErr = err.message ?: err.javaClass.simpleName
                }
            }
            if (ipv4Lan.isBound) {
                ipv4Lan.sendDiscoveryBeaconAndPrune()
            }
            val nowCutoff = System.currentTimeMillis()
            val peerCutoff = nowCutoff - AutoInterfaceCodec.PEER_TIMEOUT_MS
            val frameCutoff = nowCutoff - AutoInterfaceCodec.FRAME_DEDUP_TTL_MS
            peers.entries.removeIf { it.value.second < peerCutoff }
            lastPeerReverseAnnounceMs.entries.removeIf { it.value < peerCutoff }
            recentFrames.entries.removeIf { it.value < frameCutoff }
            withTimeoutOrNull(AutoInterfaceCodec.ANNOUNCE_INTERVAL_MS) { networkChangeSignal.receive() }
        }
    }

    private fun handleDiscoveryPacket(
        pkt: DatagramPacket,
        localIp: String,
        netIf: NetworkInterface,
        localToken: ByteArray,
        unicastPort: Int,
    ) {
        val sender = pkt.address as? Inet6Address ?: return
        val senderIp = AutoInterfaceCodec.normalizeLinkLocalIpv6(sender.hostAddress.orEmpty())
        if (senderIp.isEmpty()) return
        val payload = pkt.data.copyOfRange(0, pkt.length)
        if (!AutoInterfaceCodec.verifyDiscoveryToken(groupId, senderIp, payload)) return

        if (senderIp == localIp) {
            multicastEcho.set(true)
            return
        }

        val nowMs = System.currentTimeMillis()
        val scopedSender = runCatching {
            Inet6Address.getByAddress(null, sender.address, netIf)
        }.getOrDefault(sender)
        val isNewPeer = peers.put(senderIp, scopedSender to nowMs) == null
        if (isNewPeer) onPeerDiscovered?.invoke(senderIp)

        val lastReverse = lastPeerReverseAnnounceMs[senderIp] ?: 0L
        if (nowMs - lastReverse >= 4_500L) {
            lastPeerReverseAnnounceMs[senderIp] = nowMs
            val senderSock = unicastDiscoverySocket ?: dataSocket
            if (senderSock != null) {
                runCatching {
                    val reversePkt = DatagramPacket(localToken, localToken.size, scopedSender, unicastPort)
                    senderSock.send(reversePkt)
                    lastSendErr = null
                }.onFailure { err ->
                    lastSendErr = err.message ?: err.javaClass.simpleName
                }
            }
        }
    }

    private fun teardownBoundSockets() {
        online.set(false)
        multicastEcho.set(false)
        boundInterfaceName = null
        boundLocalIp = null
        boundAtMs = 0L
        lastSendErr = null
        jobs.forEach { it.cancel() }
        jobs.clear()
        runCatching { mcastSocket?.close() }
        runCatching { unicastDiscoverySocket?.close() }
        runCatching { dataSocket?.close() }
        mcastSocket = null
        unicastDiscoverySocket = null
        dataSocket = null
        peers.clear()
        lastPeerReverseAnnounceMs.clear()
        ipv4Lan.teardown()
    }

    override suspend fun stop() {
        running.set(false)
        starterJob?.cancel()
        starterJob = null
        teardownBoundSockets()
    }

    override suspend fun sendFrame(frame: ByteArray): Boolean = withContext(Dispatchers.IO) {
        if (!online.get()) return@withContext false
        var sent = false
        val ds = dataSocket
        if (ds != null && peers.isNotEmpty()) {
            for ((_, peerPair) in peers) {
                runCatching {
                    val pkt = DatagramPacket(frame, frame.size, peerPair.first, dataPort)
                    ds.send(pkt)
                    txCounter.addAndGet(frame.size.toLong())
                    lastSendErr = null
                    sent = true
                }.onFailure { err ->
                    lastSendErr = err.message ?: err.javaClass.simpleName
                }
            }
        }
        val sentV4Count = ipv4Lan.sendFrame(frame)
        if (sentV4Count > 0L) {
            txCounter.addAndGet(frame.size.toLong() * sentV4Count)
            sent = true
        }
        sent
    }

    private fun findActiveIpv6LinkLocal(): Pair<NetworkInterface, Inet6Address>? {
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull().orEmpty()
        val eligible = ifaces.filter { nif ->
            AutoInterfaceCodec.isEligibleLanInterfaceName(nif.name) &&
                runCatching { nif.isUp && !nif.isLoopback && !nif.isPointToPoint }.getOrDefault(false)
        }
        val sorted = eligible.sortedBy { if (it.name in preferredInterfaceNames) 0 else 1 }
        for (nif in sorted) {
            val addr = nif.inetAddresses.toList()
                .filterIsInstance<Inet6Address>()
                .firstOrNull { it.isLinkLocalAddress }
            if (addr != null) return nif to addr
        }
        return null
    }
}
