package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundDeliveryPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OutboundDeliveryPolicyTest {

    @Test
    fun choosePlanRespectsDecimalKbLimitsAndNullZeroDefaults() {
        // Default 512 KB decimal = 512_000 bytes
        assertEquals(
            OutboundDeliveryPolicy.Plan.DIRECT_OR_PROPAGATED,
            OutboundDeliveryPolicy.choosePlan(512_000, null),
        )
        assertEquals(
            OutboundDeliveryPolicy.Plan.DIRECT_ONLY_OR_QUEUE_FOR_ONLINE,
            OutboundDeliveryPolicy.choosePlan(512_001, null),
        )
        assertEquals(
            OutboundDeliveryPolicy.Plan.DIRECT_ONLY_OR_QUEUE_FOR_ONLINE,
            OutboundDeliveryPolicy.choosePlan(600_000, 0),
        )
        assertEquals(
            OutboundDeliveryPolicy.Plan.DIRECT_ONLY_OR_QUEUE_FOR_ONLINE,
            OutboundDeliveryPolicy.choosePlan(600_000, -5),
        )
        assertEquals(
            OutboundDeliveryPolicy.Plan.DIRECT_OR_PROPAGATED,
            OutboundDeliveryPolicy.choosePlan(43_672_630, 100_000),
        )
    }

    @Test
    fun shouldQueueAfterSendResultCoversAllOutcomesAndPlans() {
        val relayOk = OutboundDeliveryPolicy.Plan.DIRECT_OR_PROPAGATED
        val directOnly = OutboundDeliveryPolicy.Plan.DIRECT_ONLY_OR_QUEUE_FOR_ONLINE

        assertFalse(OutboundDeliveryPolicy.shouldQueueAfterSendResult(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, relayOk))
        assertFalse(OutboundDeliveryPolicy.shouldQueueAfterSendResult(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, directOnly))
        assertFalse(OutboundDeliveryPolicy.shouldQueueAfterSendResult(LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED, relayOk))

        assertTrue(OutboundDeliveryPolicy.shouldQueueAfterSendResult(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, relayOk))
        assertTrue(OutboundDeliveryPolicy.shouldQueueAfterSendResult(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, directOnly))
        assertFalse(OutboundDeliveryPolicy.shouldQueueAfterSendResult(LxmfRouter.DeliveryOutcome.FAILED_REJECTED, relayOk))
        assertTrue(OutboundDeliveryPolicy.shouldQueueAfterSendResult(LxmfRouter.DeliveryOutcome.FAILED_REJECTED, directOnly))
    }
}
