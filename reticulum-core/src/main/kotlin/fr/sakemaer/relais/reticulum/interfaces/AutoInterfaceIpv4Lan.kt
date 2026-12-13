package fr.sakemaer.relais.reticulum.interfaces

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

/**
 * IPv4 subnet-broadcast discovery + UDP transport companion for [JvmAutoInterface].
 * Keeps standard IPv6 `AutoInterface` intact while ensuring LAN peer discovery and direct
 * Wi-Fi delivery on routers/ISP boxes that filter IPv6 multicast between wireless clients.
 */
internal class AutoInterfaceIpv4Lan(
    private val groupId: String,
    private val discoveryPort: Int = AutoInterfaceCodec.DEFAULT_IPV4_DISCOVERY_PORT,
    private val dataPort: Int = AutoInterfaceCodec.DEFAULT_IPV4_DATA_PORT,
    private val preferredInterfaceNames: Set<String> = setOf("wlan0", "eth0", "en0"),
) {
    data class BoundV4Endpoint(
        val netIf: NetworkInterface,
        val localAddr: Inet4Address,
        val broadcastAddr: InetAddress,
    )

    private val peers = ConcurrentHashMap<String, Pair<Inet4Address, Long>>()
    private val lastReverseMs = ConcurrentHashMap<String, Long>()
    private val jobs = ArrayList<Job>()

    @Volatile
    private var discoverySocket: DatagramSocket? = null
    @Volatile
    private var dataSocket: DatagramSocket? = null
    @Volatile
    private var boundEndpoint: BoundV4Endpoint? = null
    @Volatile
    private var localToken: ByteArray? = null

    @Volatile
    var lastSendError: String? = null
        private set

    val isBound: Boolean get() = boundEndpoint != null && discoverySocket != null && dataSocket != null
    val boundInterfaceName: String? get() = boundEndpoint?.netIf?.name
    val boundLocalIp: String? get() = boundEndpoint?.localAddr?.hostAddress

    fun activePeerCount(): Int = peers.size

    fun findActiveIpv4(): BoundV4Endpoint? {
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull().orEmpty()
        val eligible = ifaces.filter { nif ->
            AutoInterfaceCodec.isEligibleLanInterfaceName(nif.name) &&
                runCatching { nif.isUp && !nif.isLoopback && !nif.isPointToPoint }.getOrDefault(false)
        }.sortedBy { if (it.name in preferredInterfaceNames) 0 else 1 }

        for (nif in eligible) {
            for (ifAddr in nif.interfaceAddresses) {
                val addr = ifAddr.address as? Inet4Address ?: continue
                if (addr.isLoopbackAddress) continue
                val bcast = ifAddr.broadcast ?: InetAddress.getByName("255.255.255.255")
                return BoundV4Endpoint(nif, addr, bcast)
            }
        }
        return null
    }

    fun bindAndLaunch(
        endpoint: BoundV4Endpoint,
        scope: CoroutineScope,
        socketBinder: ((DatagramSocket) -> Unit)?,
        isRunning: () -> Boolean,
        onInboundFrame: (ByteArray) -> Unit,
        onPeerDiscovered: (String) -> Unit,
    ): Boolean {
        val localIp = endpoint.localAddr.hostAddress.orEmpty()
        if (localIp.isEmpty()) return false
        val tok = AutoInterfaceCodec.computeIpv4DiscoveryToken(groupId, localIp)

        val discSock = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(discoveryPort))
                runCatching { socketBinder?.invoke(this) }
            }
        }.getOrNull()

        val dSock = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                runCatching { receiveBufferSize = 512 * 1024 }
                bind(InetSocketAddress(endpoint.localAddr, dataPort))
                runCatching { socketBinder?.invoke(this) }
            }
        }.getOrNull()

        if (discSock == null || dSock == null) {
            runCatching { discSock?.close() }
            runCatching { dSock?.close() }
            return false
        }

        discoverySocket = discSock
        dataSocket = dSock
        boundEndpoint = endpoint
        localToken = tok

        jobs += scope.launch {
            val buf = ByteArray(128)
            while (isActive && isRunning()) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    discSock.receive(pkt)
                } catch (_: Exception) {
                    break
                }
                val sender = pkt.address as? Inet4Address ?: continue
                val senderIp = sender.hostAddress.orEmpty()
                if (senderIp.isEmpty() || senderIp == localIp) continue
                val payload = pkt.data.copyOfRange(0, pkt.length)
                if (!AutoInterfaceCodec.verifyIpv4DiscoveryToken(groupId, senderIp, payload)) continue

                val nowMs = System.currentTimeMillis()
                val isNew = peers.put(senderIp, sender to nowMs) == null
                if (isNew) onPeerDiscovered(senderIp)

                val prevRev = lastReverseMs[senderIp] ?: 0L
                if (nowMs - prevRev >= 4_500L) {
                    lastReverseMs[senderIp] = nowMs
                    runCatching {
                        discSock.send(DatagramPacket(tok, tok.size, sender, discoveryPort))
                    }
                }
            }
        }

        jobs += scope.launch {
            val buf = ByteArray(4096)
            while (isActive && isRunning()) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    dSock.receive(pkt)
                } catch (_: Exception) {
                    break
                }
                if (pkt.length > 0) {
                    onInboundFrame(pkt.data.copyOfRange(0, pkt.length))
                }
            }
        }
        return true
    }

    fun sendDiscoveryBeaconAndPrune() {
        val ep = boundEndpoint ?: return
        val tok = localToken ?: return
        val ds = discoverySocket ?: return
        runCatching {
            ds.send(DatagramPacket(tok, tok.size, ep.broadcastAddr, discoveryPort))
            lastSendError = null
        }.onFailure { err ->
            lastSendError = err.message ?: err.javaClass.simpleName
        }
        val peerCutoff = System.currentTimeMillis() - AutoInterfaceCodec.PEER_TIMEOUT_MS
        peers.entries.removeIf { it.value.second < peerCutoff }
        lastReverseMs.entries.removeIf { it.value < peerCutoff }
    }

    fun sendFrame(frame: ByteArray): Long {
        val ds = dataSocket ?: return 0L
        if (peers.isEmpty()) return 0L
        var sentCount = 0L
        for ((_, peerPair) in peers) {
            runCatching {
                ds.send(DatagramPacket(frame, frame.size, peerPair.first, dataPort))
                sentCount++
                lastSendError = null
            }.onFailure { err ->
                lastSendError = err.message ?: err.javaClass.simpleName
            }
        }
        return sentCount
    }

    fun teardown() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        runCatching { discoverySocket?.close() }
        runCatching { dataSocket?.close() }
        discoverySocket = null
        dataSocket = null
        boundEndpoint = null
        localToken = null
        peers.clear()
        lastReverseMs.clear()
        lastSendError = null
    }
}
