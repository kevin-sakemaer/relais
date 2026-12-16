package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.reticulum.interfaces.JvmAutoInterface
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages live Desktop network interfaces using non-disruptive diff reloads and exposes live status/error summaries.
 */
class DesktopInterfacesManager(
    private val identityDao: DesktopIdentityNetworkDao,
    private val onLanPeerDiscovered: (String) -> Unit,
    private val onTcpConnected: (String) -> Unit,
    private val onStatusChanged: () -> Unit,
) {
    private val activeInterfaces = ConcurrentHashMap<String, RnsInterface>()

    suspend fun reloadInterfaces(
        transport: RnsTransport,
        scope: CoroutineScope,
        enableNetworkSockets: Boolean,
    ) {
        if (!enableNetworkSockets) {
            stopAll(transport)
            return
        }
        val rows = identityDao.getInterfaces()
        val rowsById = rows.associateBy { it.id }
        val wantedIds = rows.asSequence().filter { it.enabled }.map { it.id }.toSet()

        for ((id, iface) in activeInterfaces.entries.toList()) {
            val row = rowsById[id]
            val tcpChanged = iface is TcpClientInterface && row != null && (
                iface.name != row.name.trim() ||
                    iface.host != row.host.trim() ||
                    iface.port != row.port.coerceIn(1, 65535) ||
                    iface.ifacNetName != row.ifacNetName.trim() ||
                    iface.ifacPassphrase != row.ifacPassphrase.trim()
                )
            if (id !in wantedIds || tcpChanged) {
                transport.unregisterInterface(id)
                runCatching { iface.stop() }
                activeInterfaces.remove(id)
            }
        }

        for (cfg in rows) {
            if (!cfg.enabled || activeInterfaces.containsKey(cfg.id)) continue
            val iface: RnsInterface = when (cfg.type) {
                "AUTO_LAN" -> JvmAutoInterface(
                    id = cfg.id,
                    name = cfg.name,
                    groupId = cfg.groupId,
                    scope = scope,
                    onPeerDiscovered = { _ -> onLanPeerDiscovered(cfg.id) },
                )
                "TCP_CLIENT" -> {
                    val cleanHost = cfg.host.trim()
                    if (cleanHost.isEmpty()) continue
                    val cleanName = cfg.name.trim().ifBlank { cleanHost }
                    TcpClientInterface(
                        id = cfg.id,
                        name = cleanName,
                        host = cleanHost,
                        port = cfg.port.coerceIn(1, 65535),
                        ifacNetName = cfg.ifacNetName.trim(),
                        ifacPassphrase = cfg.ifacPassphrase.trim(),
                        scope = scope,
                        onConnected = onTcpConnected,
                        onStatusChanged = { onStatusChanged() },
                    )
                }
                else -> continue
            }
            activeInterfaces[cfg.id] = iface
            transport.registerInterface(iface)
            scope.launch { iface.start() }
        }
    }

    fun onlineInterfaceSummaries(): List<SharedInterfaceConfig> =
        identityDao.getInterfaces().map { cfg ->
            val live = activeInterfaces[cfg.id]
            val warn = (live as? TcpClientInterface)?.statusWarning()
            cfg.copy(
                isOnline = live?.isOnline == true,
                rxBytes = live?.rxBytes ?: 0L,
                txBytes = live?.txBytes ?: 0L,
                statusWarning = warn,
            )
        }

    suspend fun stopAll(transport: RnsTransport?) {
        for ((id, iface) in activeInterfaces.entries.toList()) {
            transport?.unregisterInterface(id)
            runCatching { iface.stop() }
            activeInterfaces.remove(id)
        }
    }
}
