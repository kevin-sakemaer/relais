package fr.sakemaer.relais.shared.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Signals that an outbound transfer was explicitly cancelled by the user. */
class UploadCancelledException(val messageHash: String) : CancellationException("Upload cancelled: $messageHash")

/**
 * Coordinates cooperative cancellation and reactive progress tracking for outbound transfers.
 */
class OutboundTransferRegistry {

    private val lock = Any()
    private val activeJobs = HashMap<String, Job>()
    private val cancelledHashes = HashSet<String>()
    private val _progress = MutableStateFlow<Map<String, Float?>>(emptyMap())
    val progress: StateFlow<Map<String, Float?>> = _progress.asStateFlow()

    fun isCancelled(messageHash: String): Boolean = synchronized(lock) {
        messageHash in cancelledHashes
    }

    fun clearCancelled(messageHash: String) {
        synchronized(lock) {
            cancelledHashes.remove(messageHash)
        }
    }

    suspend fun <T> runCancellable(
        messageHash: String,
        block: suspend () -> T,
    ): T = coroutineScope {
        if (isCancelled(messageHash)) throw UploadCancelledException(messageHash)
        val deferred = async { block() }
        synchronized(lock) {
            activeJobs[messageHash] = deferred
            if (messageHash in cancelledHashes) {
                deferred.cancel(UploadCancelledException(messageHash))
            }
        }
        try {
            deferred.await()
        } finally {
            synchronized(lock) {
                if (activeJobs[messageHash] === deferred) {
                    activeJobs.remove(messageHash)
                }
            }
        }
    }

    fun cancel(messageHash: String): Boolean {
        val jobToCancel: Job?
        synchronized(lock) {
            cancelledHashes.add(messageHash)
            jobToCancel = activeJobs.remove(messageHash)
            val prev = _progress.value
            if (messageHash in prev) {
                _progress.value = prev - messageHash
            }
        }
        jobToCancel?.cancel(UploadCancelledException(messageHash))
        return jobToCancel != null
    }

    fun setProgress(messageHash: String, fraction: Float?) {
        val clamped = fraction?.coerceIn(0f, 1f)
        synchronized(lock) {
            if (messageHash in cancelledHashes) return
            val prev = _progress.value
            if (messageHash !in prev || prev[messageHash] != clamped) {
                _progress.value = prev + (messageHash to clamped)
            }
        }
    }

    fun clearProgress(messageHash: String) {
        synchronized(lock) {
            val prev = _progress.value
            if (messageHash in prev) {
                _progress.value = prev - messageHash
            }
        }
    }

    fun snapshotProgress(): Map<String, Float?> = _progress.value
}
