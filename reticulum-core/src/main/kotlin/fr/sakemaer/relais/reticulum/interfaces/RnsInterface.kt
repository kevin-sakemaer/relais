package fr.sakemaer.relais.reticulum.interfaces

import fr.sakemaer.relais.reticulum.rns.RnsConstants
import kotlinx.coroutines.flow.Flow

/**
 * Transport-agnostic Reticulum physical/virtual interface abstraction.
 */
interface RnsInterface {
    enum class Kind {
        TCP_CLIENT,
        AUTO_LAN,
        RNODE_BT,
        RNODE_USB,
        BLE_MESH,
        IN_MEMORY,
    }

    val id: String
    val name: String
    val kind: Kind
    val bitrateBps: Long
    val hwMtu: Int
        get() = when (kind) {
            Kind.TCP_CLIENT, Kind.IN_MEMORY -> RnsConstants.MAX_LINK_MTU
            Kind.AUTO_LAN -> RnsConstants.AUTO_LAN_HW_MTU
            else -> RnsConstants.MTU
        }
    val preferredLinkMtu: Int
        get() = when (kind) {
            Kind.TCP_CLIENT -> RnsConstants.MAX_LINK_MTU
            Kind.AUTO_LAN -> RnsConstants.AUTO_LAN_HW_MTU
            else -> RnsConstants.MTU
        }
    val isOnline: Boolean
    val txBytes: Long
    val rxBytes: Long
    val incomingFrames: Flow<ByteArray>

    suspend fun start()
    suspend fun stop()
    suspend fun sendFrame(frame: ByteArray): Boolean
}
