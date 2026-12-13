package fr.sakemaer.relais.features.messaging.domain.model

enum class MessageDeliveryStatus {
    SENDING,
    QUEUED_WAITING_ONLINE,
    SENT_DIRECT,
    SENT_RELAY,
    DELIVERED,
    RECEIVED,
    FAILED,
}
