package fr.sakemaer.relais.service

import android.content.Context
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.drivers.AndroidAutoInterfaceDriver
import fr.sakemaer.relais.reticulum.drivers.AndroidBleMeshDriver
import fr.sakemaer.relais.reticulum.drivers.AndroidRNodeBtDriver
import fr.sakemaer.relais.reticulum.drivers.AndroidRNodeUsbDriver
import fr.sakemaer.relais.reticulum.drivers.AndroidTcpClientDriver
import fr.sakemaer.relais.reticulum.interfaces.RNodeProtocol
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import fr.sakemaer.relais.data.db.InterfaceConfigRow
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import java.util.concurrent.ConcurrentHashMap

class RelaisDriversManager(
    private val appContext: Context,
    private val networkDao: NetworkAndCallsDao,
) {
    private val activeDrivers = ConcurrentHashMap<String, RnsInterface>()

    @Volatile
    var onTcpConnected: ((String) -> Unit)? = null

    @Volatile
    var onLanPeerDiscovered: ((String) -> Unit)? = null

    @Volatile
    var onInterfaceStatusChanged: (() -> Unit)? = null

    fun hasAnyOnline(): Boolean = activeDrivers.values.any { it.isOnline }

    fun hasAnyTcpOnline(): Boolean = activeDrivers.values.any { it is TcpClientInterface && it.isOnline }

    fun hasConnectedDeviceInterfacesEnabled(): Boolean =
        networkDao.listInterfaces().any {
            it.enabled && (it.type == "BLE_MESH" || it.type == "RNODE_USB" || it.type == "RNODE_BT")
        }

    fun isBleEnabled(): Boolean =
        networkDao.listInterfaces().any { it.enabled && it.type == "BLE_MESH" }

    fun notifyNetworkChanged(forceTcpReconnect: Boolean = false) {
        for (driver in activeDrivers.values) {
            when (driver) {
                is TcpClientInterface -> if (forceTcpReconnect) driver.forceReconnect() else driver.nudgeReconnect()
                is AndroidAutoInterfaceDriver -> driver.onNetworkChanged()
            }
        }
    }

    fun notifyNetworkLost() {
        for (driver in activeDrivers.values) {
            if (driver is TcpClientInterface) {
                driver.forceReconnect()
            }
        }
    }

    suspend fun reloadInterfaces(
        transport: RnsTransport,
        localIdentity: RnsIdentity,
        scope: CoroutineScope,
    ) {
        val rows = networkDao.listInterfaces()
        val rowsById = rows.associateBy { it.id }
        val wantedIds = rows.filter { it.enabled }.map { it.id }.toSet()

        for ((id, iface) in activeDrivers.entries.toList()) {
            val row = rowsById[id]
            val tcpChanged = iface is TcpClientInterface && row != null && (
                iface.host != row.host.trim() ||
                    iface.port != row.port.coerceIn(1, 65535) ||
                    iface.ifacNetName != row.ifacNetName.trim() ||
                    iface.ifacPassphrase != row.ifacPassphrase.trim()
                )
            if (id !in wantedIds || tcpChanged) {
                transport.unregisterInterface(id)
                runCatching { iface.stop() }
                activeDrivers.remove(id)
            }
        }

        for (row in rows) {
            if (!row.enabled || activeDrivers.containsKey(row.id)) continue
            val driver = createDriver(row, localIdentity, scope) ?: continue
            activeDrivers[row.id] = driver
            transport.registerInterface(driver)
            runCatching { driver.start() }
        }
    }

    private fun createDriver(
        row: InterfaceConfigRow,
        localIdentity: RnsIdentity,
        scope: CoroutineScope,
    ): RnsInterface? = when (row.type) {
        "TCP_CLIENT" -> if (row.host.isBlank()) null else AndroidTcpClientDriver.create(
            id = row.id,
            name = row.name,
            host = row.host,
            port = row.port,
            scope = scope,
            ifacNetName = row.ifacNetName,
            ifacPassphrase = row.ifacPassphrase,
            onConnected = { ifaceId -> onTcpConnected?.invoke(ifaceId) },
            onStatusChanged = { onInterfaceStatusChanged?.invoke() },
        )
        "AUTO_LAN" -> AndroidAutoInterfaceDriver(
            context = appContext,
            id = row.id,
            name = row.name,
            groupId = row.groupId,
            scope = scope,
            onPeerDiscovered = { onLanPeerDiscovered?.invoke(row.id) },
        )
        "BLE_MESH" -> AndroidBleMeshDriver(appContext, row.id, row.name, localIdentity.identityHash)
        "RNODE_USB" -> AndroidRNodeUsbDriver(
            appContext,
            row.id,
            row.name,
            RNodeProtocol.RadioConfig(row.freqHz, row.bandwidthHz.toInt(), row.txPowerDbm, row.spreadingFactor, row.codingRate),
            scope,
        )
        "RNODE_BT" -> AndroidRNodeBtDriver(
            appContext,
            row.id,
            row.name,
            row.btAddress,
            RNodeProtocol.RadioConfig(row.freqHz, row.bandwidthHz.toInt(), row.txPowerDbm, row.spreadingFactor, row.codingRate),
            scope,
        )
        else -> null
    }

    fun collectStatuses(): List<RelaisRuntimeState.InterfaceStatus> {
        val configured = networkDao.listInterfaces().associateBy { it.id }
        return activeDrivers.values.map { drv ->
            val cfg = configured[drv.id]
            val warn = when (drv) {
                is AndroidAutoInterfaceDriver -> drv.statusWarning()
                is TcpClientInterface -> drv.statusWarning()
                else -> null
            }
            RelaisRuntimeState.InterfaceStatus(
                id = drv.id,
                name = cfg?.name ?: drv.name,
                type = cfg?.type ?: drv.kind.name,
                online = drv.isOnline,
                txBytes = drv.txBytes,
                rxBytes = drv.rxBytes,
                warning = warn,
            )
        }.sortedBy { it.name }
    }

    fun lanPeerCount(): Int =
        activeDrivers.values.filterIsInstance<AndroidAutoInterfaceDriver>().sumOf { it.activePeerCount() }

    fun bleOnline(): Boolean =
        activeDrivers.values.filterIsInstance<AndroidBleMeshDriver>().any { it.isOnline }

    fun loraOnline(): Boolean =
        activeDrivers.values.any { (it is AndroidRNodeUsbDriver || it is AndroidRNodeBtDriver) && it.isOnline }

    suspend fun stopAll(transport: RnsTransport?) {
        for ((id, drv) in activeDrivers.entries.toList()) {
            transport?.unregisterInterface(id)
            runCatching { drv.stop() }
            activeDrivers.remove(id)
        }
    }
}
