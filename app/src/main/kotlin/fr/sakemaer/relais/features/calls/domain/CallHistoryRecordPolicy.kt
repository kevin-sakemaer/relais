package fr.sakemaer.relais.features.calls.domain

/**
 * Pure policy computing direction, read state, talk duration, and fallback display labels
 * when persisting completed LXST call records.
 */
object CallHistoryRecordPolicy {
    const val DIR_INCOMING = "INCOMING"
    const val DIR_OUTGOING = "OUTGOING"
    const val DIR_MISSED = "MISSED"

    fun resolveDirection(incoming: Boolean, answered: Boolean): String = when {
        !incoming -> DIR_OUTGOING
        answered -> DIR_INCOMING
        else -> DIR_MISSED
    }

    fun isInitiallyRead(direction: String): Boolean = direction != DIR_MISSED

    fun resolveDurationSec(
        answered: Boolean,
        answeredAtMs: Long,
        endedAtMs: Long,
    ): Int {
        if (!answered || answeredAtMs <= 0L || endedAtMs < answeredAtMs) return 0
        return ((endedAtMs - answeredAtMs) / 1000L).toInt().coerceAtLeast(1)
    }

    fun resolveDisplayLabel(
        contactName: String?,
        lxmfDestHash: String,
        peerIdentityHash: String,
    ): String = contactName?.trim()?.takeIf { it.isNotBlank() }
        ?: lxmfDestHash.trim().takeIf { it.isNotBlank() }?.take(8)
        ?: peerIdentityHash.trim().take(8)
}
