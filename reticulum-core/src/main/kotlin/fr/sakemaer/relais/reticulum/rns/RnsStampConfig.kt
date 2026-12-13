package fr.sakemaer.relais.reticulum.rns

/** Configuration for Reticulum 1.6.x Proof-of-Work stamping behavior. */
data class RnsStampConfig(
    val stampDestinations: Boolean = false,
    val destinationTargetValue: Double = RnsConstants.DEFAULT_DESTINATION_VALUE,
    val destinationLinkCost: Double = RnsConstants.DEFAULT_LR_COST,
    val stampLinkRequests: Boolean = false,
    val alwaysStampLinkRequests: Boolean = true,
    val defaultLinkRequestCost: Double = RnsConstants.DEFAULT_LR_COST,
    val stampPathRequests: Boolean = false,
    val pathRequestValue: Double = RnsConstants.DEFAULT_PR_VALUE,
    val enforceInboundStamps: Boolean = false,
    val inboundDestinationMinCost: Double = RnsConstants.DEFAULT_DESTINATION_COST,
) {
    companion object {
        val DISABLED = RnsStampConfig()
        val RETICULUM_1_6_2 = RnsStampConfig(
            stampDestinations = true,
            destinationTargetValue = RnsConstants.DEFAULT_DESTINATION_VALUE,
            destinationLinkCost = RnsConstants.DEFAULT_LR_COST,
            stampLinkRequests = true,
            alwaysStampLinkRequests = true,
            defaultLinkRequestCost = RnsConstants.DEFAULT_LR_COST,
            stampPathRequests = true,
            pathRequestValue = RnsConstants.DEFAULT_PR_VALUE,
            enforceInboundStamps = false,
            inboundDestinationMinCost = RnsConstants.DEFAULT_DESTINATION_COST,
        )
    }
}

/** Persistence port for destination PoW stamps. */
interface DestinationStampStore {
    fun loadStamp(destHashHex: String): ByteArray?
    fun saveStamp(destHashHex: String, stamp14: ByteArray, value: Double)
}
