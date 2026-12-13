package fr.sakemaer.relais.features.advanced.domain.model

data class InterfaceConfigModel(
    val id: String,
    val type: String,
    val name: String,
    val enabled: Boolean,
    val host: String,
    val port: Int,
    val groupId: String,
    val btAddress: String,
    val freqHz: Long,
    val bandwidthHz: Long,
    val txPowerDbm: Int,
    val spreadingFactor: Int,
    val codingRate: Int,
    val ifacNetName: String = "",
    val ifacPassphrase: String = "",
)

data class InterfaceStatusModel(
    val id: String,
    val name: String,
    val type: String,
    val online: Boolean,
    val txBytes: Long,
    val rxBytes: Long,
    val warning: String?,
)

data class AnnounceModel(
    val destHash: String,
    val identityHash: String,
    val publicKeyHex: String,
    val displayName: String,
    val aspect: String,
    val hops: Int,
    val viaInterface: String,
    val lastSeenMs: Long,
)

data class NomadBookmarkModel(
    val nodeHash: String,
    val path: String,
    val title: String,
    val addedAtMs: Long,
)
