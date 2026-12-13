package fr.sakemaer.relais.features.messaging.domain

import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus

enum class OutgoingStatusIndicator {
    SENDING,
    QUEUED_WAITING_ONLINE,
    SENT,
    DELIVERED,
    READ,
    FAILED,
}

object MessageStatusDisplayPolicy {

    fun resolveOutgoingIndicator(
        deliveryStatus: MessageDeliveryStatus,
        peerReadAtMs: Long,
    ): OutgoingStatusIndicator = when {
        peerReadAtMs > 0L -> OutgoingStatusIndicator.READ
        deliveryStatus == MessageDeliveryStatus.SENDING -> OutgoingStatusIndicator.SENDING
        deliveryStatus == MessageDeliveryStatus.QUEUED_WAITING_ONLINE -> OutgoingStatusIndicator.QUEUED_WAITING_ONLINE
        deliveryStatus == MessageDeliveryStatus.SENT_DIRECT ||
            deliveryStatus == MessageDeliveryStatus.SENT_RELAY -> OutgoingStatusIndicator.SENT
        deliveryStatus == MessageDeliveryStatus.DELIVERED ||
            deliveryStatus == MessageDeliveryStatus.RECEIVED -> OutgoingStatusIndicator.DELIVERED
        else -> OutgoingStatusIndicator.FAILED
    }
}
