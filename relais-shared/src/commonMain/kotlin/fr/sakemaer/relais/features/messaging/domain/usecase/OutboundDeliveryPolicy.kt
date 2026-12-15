package fr.sakemaer.relais.features.messaging.domain.usecase

import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter

/**
 * Pure policy deciding whether an outbound payload can fall back to the active
 * propagation relay or must be deferred in `pending_outbound_queue` (`QUEUED_WAITING_ONLINE`)
 * until the peer comes back online for direct P2P transfer.
 */
object OutboundDeliveryPolicy {

    const val DEFAULT_PROPAGATION_LIMIT_KB = 512

    enum class Plan {
        DIRECT_OR_PROPAGATED,
        DIRECT_ONLY_OR_QUEUE_FOR_ONLINE,
    }

    fun choosePlan(
        estimatedPayloadBytes: Int,
        propagationLimitKb: Int?,
    ): Plan {
        val limitBytes = (propagationLimitKb?.takeIf { it > 0 } ?: DEFAULT_PROPAGATION_LIMIT_KB).toLong() * 1000L
        return if (estimatedPayloadBytes.toLong() <= limitBytes) {
            Plan.DIRECT_OR_PROPAGATED
        } else {
            Plan.DIRECT_ONLY_OR_QUEUE_FOR_ONLINE
        }
    }

    fun shouldQueueAfterSendResult(
        outcome: LxmfRouter.DeliveryOutcome,
        plan: Plan,
    ): Boolean = when (outcome) {
        LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC,
        LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT,
        LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED -> false
        LxmfRouter.DeliveryOutcome.FAILED_NO_PATH,
        LxmfRouter.DeliveryOutcome.FAILED_REJECTED -> true
    } && (plan == Plan.DIRECT_ONLY_OR_QUEUE_FOR_ONLINE || outcome == LxmfRouter.DeliveryOutcome.FAILED_NO_PATH)
}
