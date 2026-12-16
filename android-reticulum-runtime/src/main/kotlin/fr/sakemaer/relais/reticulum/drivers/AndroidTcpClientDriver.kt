package fr.sakemaer.relais.reticulum.drivers

import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import kotlinx.coroutines.CoroutineScope

object AndroidTcpClientDriver {
    fun create(
        id: String,
        name: String,
        host: String,
        port: Int,
        scope: CoroutineScope,
        ifacNetName: String = "",
        ifacPassphrase: String = "",
        onConnected: ((String) -> Unit)? = null,
        onStatusChanged: ((String) -> Unit)? = null,
    ): TcpClientInterface = TcpClientInterface(
        id = id,
        name = name,
        host = host.trim(),
        port = port.coerceIn(1, 65535),
        ifacNetName = ifacNetName.trim(),
        ifacPassphrase = ifacPassphrase.trim(),
        scope = scope,
        onConnected = onConnected,
        onStatusChanged = onStatusChanged,
    )
}
