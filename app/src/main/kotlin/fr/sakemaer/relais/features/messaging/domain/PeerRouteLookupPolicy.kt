package fr.sakemaer.relais.features.messaging.domain

import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation

/**
 * Pure policy governing automatic Reticulum path requests when opening a 1:1 conversation
 * that lacks an active in-memory route.
 */
object PeerRouteLookupPolicy {
    const val REQUEST_COOLDOWN_MS: Long = 30_000L

    fun isValidPeerDestHash(rawDestHash: String): Boolean {
        val clean = rawDestHash.trim()
        return clean.length == 32 &&
            !SelfNoteConversation.isSelfNote(clean) &&
            clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    fun shouldRequestPathOnOpen(
        isGroup: Boolean,
        destHash: String,
        isBlocked: Boolean,
        hasLivePath: Boolean,
        onlineInterfaceIds: Set<String>,
        nowMs: Long,
        lastAttemptMs: Long,
        lastAttemptInterfaceIds: Set<String>,
    ): Boolean {
        if (isGroup || !isValidPeerDestHash(destHash) || isBlocked || hasLivePath || onlineInterfaceIds.isEmpty()) {
            return false
        }
        if (lastAttemptMs <= 0L) return true
        if ((nowMs - lastAttemptMs) >= REQUEST_COOLDOWN_MS) return true
        return onlineInterfaceIds.any { it !in lastAttemptInterfaceIds }
    }
}
