package fr.sakemaer.relais.reticulum.rns

/**
 * Spec-compliant RNS Resource transfer constants (`RNS/Resource.py` 1.6.2).
 */
object RnsResourceConstants {
    const val SDU = 464
    const val MAPHASH_LEN = 4
    const val RANDOM_HASH_SIZE = 4
    const val HASHMAP_MAX_LEN = 74
    const val WINDOW_FAST = 75
    const val RECEIVER_WINDOW = 16
    const val WINDOW_MIN = 4
    const val WINDOW_SLOW_MAX = 10
    const val WINDOW_FLEXIBILITY = 4
    const val FAST_LINK_RTT_THRESHOLD_SEC = 1.5
    const val COLLISION_GUARD_SIZE = 2 * WINDOW_FAST + HASHMAP_MAX_LEN // 224
    const val ADV_MAX_MDU = 431

    const val MAX_ADV_RETRIES = 4
    const val PROCESSING_GRACE_MS = 1_000L
    const val ADV_RETRY_MIN_MS = 1_500L
    const val ADV_RETRY_MAX_MS = 8_000L

    fun computeAdvRetryDelayMs(rttSeconds: Double, attempt: Int): Long =
        ((rttSeconds * 1_000.0 * 3.0) + PROCESSING_GRACE_MS + attempt * 500L)
            .toLong()
            .coerceIn(ADV_RETRY_MIN_MS, ADV_RETRY_MAX_MS)

    fun computeNextWindow(currentWindow: Int, rttSeconds: Double, hadTimeout: Boolean): Int {
        val maxWin = if (rttSeconds <= FAST_LINK_RTT_THRESHOLD_SEC) WINDOW_FAST else WINDOW_SLOW_MAX
        if (hadTimeout) return (currentWindow / 2).coerceIn(WINDOW_MIN, maxWin)
        val step = if (rttSeconds <= 0.5) 8 else WINDOW_FLEXIBILITY
        return (currentWindow + step).coerceIn(WINDOW_MIN, maxWin)
    }

    const val MAX_SEGMENT_BYTES = 1 * 1024 * 1024 - 1
    const val MAX_SPLIT_TOTAL_BYTES = 1_073_741_824 + 32 * 1024 * 1024

    const val HASHMAP_IS_NOT_EXHAUSTED = 0x00
    const val HASHMAP_IS_EXHAUSTED = 0xFF
    const val HASHMAP_IS_EMPTY = 0xFE

    const val FLAG_ENCRYPTED = 0x01
    const val FLAG_COMPRESSED = 0x02
    const val FLAG_SPLIT = 0x04
    const val FLAG_HAS_METADATA = 0x20
}
