package fr.sakemaer.relais.features.calls.domain.model

data class CallHistoryModel(
    val id: Long,
    val peerDestHash: String,
    val peerIdentityHash: String,
    val contactLabel: String,
    val direction: String,
    val startedAtMs: Long,
    val durationSec: Int,
    val statusReason: String,
    val isRead: Boolean,
    val hasVideo: Boolean = false,
)
