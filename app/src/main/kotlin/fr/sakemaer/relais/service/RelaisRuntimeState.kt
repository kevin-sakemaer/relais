package fr.sakemaer.relais.service

import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot
import fr.sakemaer.relais.reticulum.rns.PeerLinkMetricsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object RelaisRuntimeState {

    data class InterfaceStatus(
        val id: String,
        val name: String,
        val type: String,
        val online: Boolean,
        val txBytes: Long,
        val rxBytes: Long,
        val warning: String? = null,
    )

    enum class ConnectivityBadge {
        CONNECTED,
        LOCAL_ONLY,
        OFFLINE,
        CONNECTING,
    }

    data class Snapshot(
        val running: Boolean = false,
        val displayName: String = "",
        val identityHash: String = "",
        val lxmfDestHex: String = "",
        val publicKeyHex: String = "",
        val tcpOnlineCount: Int = 0,
        val tcpTotalCount: Int = 0,
        val lanPeerCount: Int = 0,
        val bleEnabled: Boolean = false,
        val bleOnline: Boolean = false,
        val loraOnline: Boolean = false,
        val activePropagationHex: String = "",
        val propagationLimitKb: Int = 512,
        val lastSyncMs: Long = 0L,
        val interfaceStatuses: List<InterfaceStatus> = emptyList(),
        val callSnapshot: LxstCallEngine.CallSnapshot = LxstCallEngine.CallSnapshot(),
        val videoCallSnapshot: VideoCallSnapshot = VideoCallSnapshot(),
        val activeCallLabel: String = "",
        val activeCallDestHash: String = "",
        val activeCallIsUnknown: Boolean = false,
        val inboundMessageSeq: Long = 0L,
    ) {
        val connectivityBadge: ConnectivityBadge
            get() = when {
                !running -> ConnectivityBadge.CONNECTING
                tcpOnlineCount > 0 || loraOnline -> ConnectivityBadge.CONNECTED
                lanPeerCount > 0 || bleOnline -> ConnectivityBadge.LOCAL_ONLY
                else -> ConnectivityBadge.OFFLINE
            }

        val isReadyForDelivery: Boolean
            get() = connectivityBadge == ConnectivityBadge.CONNECTED ||
                connectivityBadge == ConnectivityBadge.LOCAL_ONLY

        val showOfflineBlePrompt: Boolean
            get() = running && tcpOnlineCount == 0 && lanPeerCount == 0 && !bleEnabled && !loraOnline
    }

    data class PeerRouteSnapshot(
        val interfaceType: String,
        val interfaceId: String,
        val hops: Int,
    )

    private val _snapshot = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = _snapshot.asStateFlow()

    private val _uploadProgress = MutableStateFlow<Map<String, Float?>>(emptyMap())
    val uploadProgress: StateFlow<Map<String, Float?>> = _uploadProgress.asStateFlow()

    private val _peerRoutes = MutableStateFlow<Map<String, PeerRouteSnapshot>>(emptyMap())
    val peerRoutes: StateFlow<Map<String, PeerRouteSnapshot>> = _peerRoutes.asStateFlow()

    private val _peerLinkMetrics = MutableStateFlow<Map<String, PeerLinkMetricsStore.Metric>>(emptyMap())
    val peerLinkMetrics: StateFlow<Map<String, PeerLinkMetricsStore.Metric>> = _peerLinkMetrics.asStateFlow()

    @Volatile
    var activeCallEngine: LxstCallEngine? = null

    @Volatile
    var isSplitLayoutActive: Boolean = false

    fun update(transform: (Snapshot) -> Snapshot) {
        _snapshot.update(transform)
    }

    fun recordInboundMessagePulse() {
        update { it.copy(inboundMessageSeq = it.inboundMessageSeq + 1L) }
    }

    fun setUploadProgress(messageHash: String, fraction: Float?) {
        val clamped = fraction?.coerceIn(0f, 1f)
        _uploadProgress.update { prev ->
            if (prev.containsKey(messageHash) && prev[messageHash] == clamped) prev
            else prev + (messageHash to clamped)
        }
    }

    fun clearUploadProgress(messageHash: String) {
        _uploadProgress.update { prev ->
            if (!prev.containsKey(messageHash)) prev else prev - messageHash
        }
    }

    fun seedPeerRoutes(routes: Map<String, PeerRouteSnapshot>) {
        if (routes.isEmpty()) return
        _peerRoutes.update { prev ->
            val next = LinkedHashMap(prev)
            for ((rawKey, snap) in routes) {
                val key = rawKey.trim().lowercase()
                if (key.isNotEmpty() && !next.containsKey(key)) {
                    next[key] = snap
                }
            }
            next
        }
    }

    fun setPeerRoute(destHashHex: String, route: PeerRouteSnapshot) {
        val key = destHashHex.trim().lowercase()
        if (key.isEmpty()) return
        _peerRoutes.update { prev ->
            if (prev[key] == route) prev else prev + (key to route)
        }
    }

    fun clearPeerRoute(destHashHex: String) {
        val key = destHashHex.trim().lowercase()
        _peerRoutes.update { prev ->
            if (!prev.containsKey(key)) prev else prev - key
        }
    }

    fun clearAllPeerRoutes() {
        _peerRoutes.value = emptyMap()
    }

    fun setPeerLinkMetric(destHashHex: String, metric: PeerLinkMetricsStore.Metric) {
        val key = destHashHex.trim().lowercase()
        if (key.isEmpty()) return
        _peerLinkMetrics.update { prev ->
            if (prev[key] == metric) prev else prev + (key to metric)
        }
    }

    fun clearAllPeerLinkMetrics() {
        _peerLinkMetrics.value = emptyMap()
    }
}
