package fr.sakemaer.relais.service

import kotlinx.coroutines.delay

internal fun resolveKnownPublicKeyHex(contactPkHex: String?, announcePkHex: String?): String? {
    val cleanContact = contactPkHex?.trim()?.lowercase()?.takeIf { it.length == 128 }
    if (cleanContact != null) return cleanContact
    return announcePkHex?.trim()?.lowercase()?.takeIf { it.length == 128 }
}

internal suspend fun awaitPathAndIdentity(
    hasPath: () -> Boolean,
    hasIdentity: () -> Boolean,
    requestPath: suspend () -> Unit,
    timeoutMs: Long = 4_000L,
    pollIntervalMs: Long = 100L,
) {
    if (hasPath() && hasIdentity()) return
    requestPath()
    var waitedMs = 0L
    while (waitedMs < timeoutMs && !(hasPath() && hasIdentity())) {
        delay(pollIntervalMs)
        waitedMs += pollIntervalMs
    }
}
