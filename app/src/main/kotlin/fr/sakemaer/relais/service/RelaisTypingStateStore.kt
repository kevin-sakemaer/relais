package fr.sakemaer.relais.service

import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 100% in-memory ephemeral store for peer typing and voice-recording states.
 * Never writes to SQLite, auto-expires entries after their TTL, and clears immediately when a real message arrives.
 */
object RelaisTypingStateStore {

    private val lock = Any()
    private val expiryScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pruneJob: Job? = null

    private val _activeByConversation = MutableStateFlow<Map<String, List<PeerTypingState>>>(emptyMap())
    val activeByConversation: StateFlow<Map<String, List<PeerTypingState>>> = _activeByConversation.asStateFlow()

    fun recordTyping(
        conversationId: String,
        senderDestHash: String,
        kind: TypingKind?,
        ttlMs: Long = TypingIndicatorPolicy.DEFAULT_DISPLAY_TTL_MS,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val convKey = conversationId.trim().lowercase()
        val senderKey = senderDestHash.trim().lowercase()
        if (convKey.isBlank() || senderKey.isBlank()) return
        if (kind == null) {
            clearSenderInConversation(convKey, senderKey)
            return
        }
        val expiresAt = nowMs + ttlMs.coerceAtLeast(1_000L)
        synchronized(lock) {
            val purged = pruneLocked(_activeByConversation.value, nowMs)
            val currentList = purged[convKey].orEmpty().filterNot { it.senderDestHash == senderKey }
            val nextEntry = PeerTypingState(
                conversationId = convKey,
                senderDestHash = senderKey,
                kind = kind,
                expiresAtMs = expiresAt,
            )
            _activeByConversation.value = purged + (convKey to (currentList + nextEntry))
            reschedulePruneLocked(nowMs)
        }
    }

    fun clearSenderInConversation(conversationId: String, senderDestHash: String) {
        val convKey = conversationId.trim().lowercase()
        val senderKey = senderDestHash.trim().lowercase()
        if (convKey.isBlank() || senderKey.isBlank()) return
        synchronized(lock) {
            val prev = _activeByConversation.value
            val list = prev[convKey] ?: return
            val filtered = list.filterNot { it.senderDestHash == senderKey }
            if (filtered.size == list.size) return
            _activeByConversation.value = if (filtered.isEmpty()) prev - convKey else prev + (convKey to filtered)
            reschedulePruneLocked(System.currentTimeMillis())
        }
    }

    fun pruneExpired(nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            val purged = pruneLocked(_activeByConversation.value, nowMs)
            if (purged != _activeByConversation.value) {
                _activeByConversation.value = purged
            }
            reschedulePruneLocked(nowMs)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            pruneJob?.cancel()
            pruneJob = null
            _activeByConversation.update { emptyMap() }
        }
    }

    private fun pruneLocked(
        source: Map<String, List<PeerTypingState>>,
        nowMs: Long,
    ): Map<String, List<PeerTypingState>> {
        if (source.isEmpty()) return source
        val out = LinkedHashMap<String, List<PeerTypingState>>(source.size)
        for ((conv, list) in source) {
            val kept = list.filter { it.expiresAtMs > nowMs }
            if (kept.isNotEmpty()) out[conv] = kept
        }
        return out
    }

    private fun reschedulePruneLocked(nowMs: Long) {
        pruneJob?.cancel()
        val earliest = _activeByConversation.value.values
            .asSequence()
            .flatten()
            .minOfOrNull { it.expiresAtMs } ?: run {
            pruneJob = null
            return
        }
        val waitMs = (earliest - nowMs).coerceAtLeast(25L)
        pruneJob = expiryScope.launch {
            delay(waitMs)
            pruneExpired(System.currentTimeMillis())
        }
    }
}
