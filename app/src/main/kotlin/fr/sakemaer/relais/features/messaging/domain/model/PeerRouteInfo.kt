package fr.sakemaer.relais.features.messaging.domain.model

enum class PeerTransportKind {
    LOCAL,
    INTERNET,
    BLE,
    LORA,
    OTHER,
}

data class PeerRouteInfo(
    val transportKind: PeerTransportKind,
    val hops: Int,
)

object PeerRouteClassifier {
    fun classify(interfaceTypeOrKind: String?, interfaceId: String?): PeerTransportKind {
        val normalizedType = interfaceTypeOrKind?.trim()?.uppercase().orEmpty()
        val normalizedId = interfaceId?.trim()?.lowercase().orEmpty()
        return when {
            normalizedType == "AUTO_LAN" || normalizedId.startsWith("auto") || normalizedId.startsWith("lan") ->
                PeerTransportKind.LOCAL
            normalizedType == "TCP_CLIENT" || normalizedId.startsWith("tcp") ->
                PeerTransportKind.INTERNET
            normalizedType == "BLE_MESH" || normalizedId.startsWith("ble") ->
                PeerTransportKind.BLE
            normalizedType == "RNODE_USB" || normalizedType == "RNODE_BT" ||
                normalizedId.startsWith("rnode") || normalizedId.startsWith("lora") ->
                PeerTransportKind.LORA
            else -> PeerTransportKind.OTHER
        }
    }

    fun fromRoute(interfaceTypeOrKind: String?, interfaceId: String?, hops: Int): PeerRouteInfo =
        PeerRouteInfo(
            transportKind = classify(interfaceTypeOrKind, interfaceId),
            hops = hops.coerceAtLeast(1),
        )
}
