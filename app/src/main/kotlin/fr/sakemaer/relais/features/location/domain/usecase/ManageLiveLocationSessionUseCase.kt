package fr.sakemaer.relais.features.location.domain.usecase

import fr.sakemaer.relais.features.location.domain.model.LiveLocationDuration
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession

interface LiveLocationSessionRepository {
    fun listActiveSessions(): List<LiveLocationSession>
    fun upsertSession(session: LiveLocationSession)
    fun deactivateSession(conversationId: String)
}

/**
 * Pure Kotlin live-location session lifecycle manager supporting bounded windows
 * (`15m`, `1h`, `8h`) and `UNLIMITED` (`expiresAtMs == null`) with safe persistence
 * and restoration after app kill or device reboot.
 */
class ManageLiveLocationSessionUseCase(
    private val repository: LiveLocationSessionRepository,
) {
    fun startSession(
        conversationId: String,
        isGroup: Boolean,
        duration: LiveLocationDuration,
        nowMs: Long,
    ): LiveLocationSession {
        val session = LiveLocationSession(
            conversationId = conversationId.trim().lowercase(),
            isGroup = isGroup,
            startedAtMs = nowMs,
            expiresAtMs = duration.millis?.let { nowMs + it },
            lastSentMs = 0L,
            active = true,
        )
        repository.upsertSession(session)
        return session
    }

    fun stopSession(conversationId: String) {
        repository.deactivateSession(conversationId.trim().lowercase())
    }

    fun markSent(session: LiveLocationSession, nowMs: Long): LiveLocationSession {
        val updated = session.copy(lastSentMs = nowMs)
        repository.upsertSession(updated)
        return updated
    }

    fun activeResumableSessions(nowMs: Long): List<LiveLocationSession> {
        val all = repository.listActiveSessions()
        val resumable = ArrayList<LiveLocationSession>(all.size)
        for (session in all) {
            if (!session.active) continue
            if (session.isExpiredAt(nowMs)) {
                repository.deactivateSession(session.conversationId)
            } else {
                resumable.add(session)
            }
        }
        return resumable
    }
}
