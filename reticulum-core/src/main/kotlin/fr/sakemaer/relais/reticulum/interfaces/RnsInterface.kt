package fr.sakemaer.relais.reticulum.interfaces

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
    val isOnline: Boolean
    val txBytes: Long
    val rxBytes: Long
    val incomingFrames: Flow<ByteArray>

    suspend fun start()
    suspend fun stop()
    suspend fun sendFrame(frame: ByteArray): Boolean
}
