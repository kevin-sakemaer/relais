package fr.sakemaer.relais.reticulum.rns

/**
 * Spec-compliant path state and announce replacement rules (`RNS/Transport.py` 1.6.2).
 */
enum class PathState {
    UNKNOWN,
    UNRESPONSIVE,
    RESPONSIVE,
}

internal object PathSelectionPolicy {
    const val MAX_RANDOM_BLOBS = 64

    fun timebaseFromRandomBlob(blob: ByteArray): Long {
        if (blob.size < 10) return 0L
        var value = 0L
        for (i in 5 until 10) {
            value = (value shl 8) or (blob[i].toLong() and 0xFFL)
        }
        return value
    }

    fun timebaseFromRandomBlobs(blobs: List<ByteArray>): Long {
        var maxTs = 0L
        for (blob in blobs) {
            val ts = timebaseFromRandomBlob(blob)
            if (ts > maxTs) maxTs = ts
        }
        return maxTs
    }

    fun containsRandomBlob(existing: List<ByteArray>, candidate: ByteArray): Boolean =
        existing.any { it.contentEquals(candidate) }

    fun appendRandomBlob(existing: List<ByteArray>, newBlob: ByteArray?): List<ByteArray> {
        if (newBlob == null || newBlob.size < 10) return existing
        if (containsRandomBlob(existing, newBlob)) return existing
        val updated = ArrayList<ByteArray>(minOf(existing.size + 1, MAX_RANDOM_BLOBS))
        val dropCount = (existing.size + 1) - MAX_RANDOM_BLOBS
        for (i in dropCount.coerceAtLeast(0) until existing.size) {
            updated.add(existing[i])
        }
        updated.add(newBlob.copyOf())
        return updated
    }

    fun shouldAcceptAnnounce(
        existing: PathTable.PathEntry?,
        maxObservedEmittedSec: Long,
        hops: Int,
        interfaceId: String,
        preferDirectLocal: Boolean,
        randomBlob: ByteArray?,
        isPathResponse: Boolean,
        nowMs: Long,
    ): Boolean {
        if (randomBlob == null) {
            return shouldAcceptLegacyUntimedUpdate(existing, hops, interfaceId, preferDirectLocal, nowMs)
        }
        if (existing == null || existing.expiresAtMs <= nowMs) {
            return true
        }
        val announceEmitted = timebaseFromRandomBlob(randomBlob)
        val pathTimebase = maxOf(timebaseFromRandomBlobs(existing.randomBlobs), maxObservedEmittedSec)
        val seenBlob = containsRandomBlob(existing.randomBlobs, randomBlob)

        if (hops < existing.hops) {
            return seenBlob || announceEmitted >= pathTimebase || isPathResponse || existing.state == PathState.UNRESPONSIVE
        }
        if (hops == existing.hops) {
            if (seenBlob) {
                return preferDirectLocal && !existing.isDirectLocal
            }
            if (announceEmitted < pathTimebase && !isPathResponse && existing.interfaceId == interfaceId) {
                return false
            }
            return announceEmitted >= pathTimebase && (
                existing.interfaceId == interfaceId ||
                    preferDirectLocal ||
                    !existing.isDirectLocal ||
                    existing.state == PathState.UNRESPONSIVE ||
                    (nowMs - existing.timestampMs) > PathTable.DIRECT_LOCAL_HOLD_MS
                )
        }

        // Candidate has strictly MORE hops than existing cached path:
        if (existing.state == PathState.UNRESPONSIVE && announceEmitted >= pathTimebase) return true
        if (seenBlob) return false
        return announceEmitted > pathTimebase
    }

    private fun shouldAcceptLegacyUntimedUpdate(
        existing: PathTable.PathEntry?,
        hops: Int,
        interfaceId: String,
        preferDirectLocal: Boolean,
        nowMs: Long,
    ): Boolean {
        if (existing == null || existing.expiresAtMs <= nowMs) return true
        if (hops < existing.hops) return true
        if (hops == existing.hops) {
            return existing.interfaceId == interfaceId ||
                preferDirectLocal ||
                !existing.isDirectLocal ||
                (nowMs - existing.timestampMs) > PathTable.DIRECT_LOCAL_HOLD_MS
        }
        return (nowMs - existing.timestampMs) > PathTable.SHORTER_PATH_HOLD_MS
    }
}
