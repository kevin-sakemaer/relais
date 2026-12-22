package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.reticulum.rns.PathTable
import fr.sakemaer.relais.reticulum.rns.RnsDestination

/**
 * Synchronously indexes LXMF delivery and propagation metadata from verified announces
 * into [PathTable] before path entries become visible via `hasPath()`.
 */
internal object LxmfAnnounceMetadataIndexer {

    private val DELIVERY_NAME_HASH =
        RnsDestination.nameHash(LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
    private val PROPAGATION_NAME_HASH =
        RnsDestination.nameHash(LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)

    fun recordIntoPathTable(info: RnsDestination.AnnounceInfo, pathTable: PathTable) {
        when {
            info.nameHash.contentEquals(DELIVERY_NAME_HASH) -> {
                val meta = LxmaUriCodec.decodeAnnounceAppData(info.appData)
                meta.stampCostExact?.let { pathTable.rememberLxmfStampCostExact(info.destinationHash, it) }
                    ?: meta.stampCost?.let { pathTable.rememberLxmfStampCost(info.destinationHash, it) }
            }
            info.nameHash.contentEquals(PROPAGATION_NAME_HASH) -> {
                val meta = LxmaUriCodec.decodePropagationAnnounceAppData(info.appData)
                meta.stampCost?.let { pathTable.rememberPropagationStampCost(info.destinationHash, it) }
                meta.stampCostExact?.let { pathTable.rememberPropagationStampCostExact(info.destinationHash, it) }
                meta.perTransferLimitKb?.takeIf { it > 0 }?.let {
                    pathTable.rememberPropagationTransferLimitKb(info.destinationHash, it)
                }
            }
        }
    }
}
