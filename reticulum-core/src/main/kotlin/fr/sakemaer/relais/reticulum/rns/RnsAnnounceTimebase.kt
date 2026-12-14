package fr.sakemaer.relais.reticulum.rns

import java.util.concurrent.ConcurrentHashMap

/**
 * Guarantees strictly monotonic 40-bit announce timestamps (`RNS/Destination.py:299-311`),
 * preventing newer announces sent within the same second from being discarded as equal timebase.
 */
object RnsAnnounceTimebase {
    private val lastEmittedSecByDest = ConcurrentHashMap<String, Long>()

    fun nextEmittedTimeSec(
        destHex: String,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): Long = lastEmittedSecByDest.compute(destHex.lowercase()) { _, prev ->
        val safeNow = nowSec.coerceAtLeast(0L)
        if (prev != null && prev >= safeNow) prev + 1L else safeNow
    }!!

    internal fun resetForTest(destHex: String? = null) {
        if (destHex == null) lastEmittedSecByDest.clear() else lastEmittedSecByDest.remove(destHex.lowercase())
    }
}
