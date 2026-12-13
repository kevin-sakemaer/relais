package fr.sakemaer.relais.reticulum.drivers

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import fr.sakemaer.relais.reticulum.interfaces.JvmAutoInterface
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/**
 * Android wrapper over [JvmAutoInterface] that holds a Wi-Fi `MulticastLock`, binds UDP sockets
 * directly to the Wi-Fi network handle when available, and exposes VPN LAN-block diagnostics.
 */
class AndroidAutoInterfaceDriver(
    context: Context,
    override val id: String,
    override val name: String,
    groupId: String,
    scope: CoroutineScope,
    onPeerDiscovered: ((String) -> Unit)? = null,
) : RnsInterface {

    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var multicastLock: WifiManager.MulticastLock? = null

    private val delegate = JvmAutoInterface(
        id = id,
        name = name,
        groupId = groupId.ifBlank { "reticulum" },
        socketBinder = { sock ->
            findWifiNetwork()?.let { net ->
                runCatching { net.bindSocket(sock) }
            }
        },
        readyToBind = { findWifiNetwork() != null },
        scope = scope,
        networkToken = { findWifiNetwork()?.networkHandle },
        onPeerDiscovered = onPeerDiscovered,
    )

    override val kind: RnsInterface.Kind get() = delegate.kind
    override val bitrateBps: Long get() = delegate.bitrateBps
    override val isOnline: Boolean get() = delegate.isOnline
    override val txBytes: Long get() = delegate.txBytes
    override val rxBytes: Long get() = delegate.rxBytes
    override val incomingFrames: Flow<ByteArray> get() = delegate.incomingFrames

    fun activePeerCount(): Int = delegate.activePeerCount()
    fun multicastEchoReceived(): Boolean = delegate.multicastEchoReceived()
    fun onNetworkChanged() { delegate.nudge() }

    @Suppress("DEPRECATION")
    fun isVpnActive(): Boolean {
        val cm = connectivityManager ?: return false
        return runCatching {
            cm.allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        }.getOrDefault(false)
    }

    fun statusWarning(): String? {
        if (!delegate.isOnline || delegate.boundElapsedMs() < 4_500L) return null
        val noTraffic = !delegate.multicastEchoReceived() && delegate.activePeerCount() == 0
        val hasSendError = delegate.lastSendError() != null
        if (isVpnActive() && (noTraffic || hasSendError)) {
            return "VPN active without LAN access — check VPN Local Network Sharing."
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun findWifiNetwork(): Network? {
        val cm = connectivityManager ?: return null
        return runCatching {
            cm.allNetworks.firstOrNull { net ->
                val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        }.getOrNull()
    }

    override suspend fun start() {
        runCatching {
            val lock = wifiManager?.createMulticastLock("RelaisAutoInterface")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
        }
        delegate.start()
    }

    override suspend fun stop() {
        delegate.stop()
        runCatching { multicastLock?.let { if (it.isHeld) it.release() } }
        multicastLock = null
    }

    override suspend fun sendFrame(frame: ByteArray): Boolean = delegate.sendFrame(frame)
}
