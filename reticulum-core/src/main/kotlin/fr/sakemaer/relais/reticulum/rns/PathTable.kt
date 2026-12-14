package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity

/**
 * Bounded path routing table, identity recall store, and packet hash deduplication cache.
 */
class PathTable(
    private val defaultPathTtlMs: Long = 7L * 24L * 3600L * 1000L,
    private val maxPacketHashes: Int = 8192,
) {
    data class PathEntry(
        val destHashHex: String,
        val nextHop: ByteArray?,
        val hops: Int,
        val interfaceId: String,
        val timestampMs: Long,
        val expiresAtMs: Long,
        val isDirectLocal: Boolean = false,
        val randomBlobs: List<ByteArray> = emptyList(),
        val state: PathState = PathState.UNKNOWN,
    )

    private val lock = Any()
    private val paths = HashMap<String, PathEntry>()
    private val maxAnnounceEmittedByDestHex = HashMap<String, Long>()
    private val identitiesByDestHex = HashMap<String, RnsIdentity>()
    private val ratchetsByDestHex = HashMap<String, ByteArray>()
    private val linkCostByDestHex = HashMap<String, Double>()
    private val lxmfStampCostByDestHex = HashMap<String, Int>()
    private val lxmfStampCostExactByDestHex = HashMap<String, Double>()
    private val propagationStampCostByDestHex = HashMap<String, Int>()
    private val propagationStampCostExactByDestHex = HashMap<String, Double>()
    private val propagationTransferLimitKbByDestHex = HashMap<String, Int>()
    private val seenPacketHashes = object : LinkedHashMap<String, Long>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > maxPacketHashes
    }

    @Volatile
    var onPathUpdated: ((destHashHex: String, entry: PathEntry?) -> Unit)? = null

    fun markPacketSeenIfNew(packetHash: ByteArray, nowMs: Long = System.currentTimeMillis()): Boolean {
        val hex = RelaisCryptoPrimitives.toHexLower(packetHash)
        synchronized(lock) {
            if (seenPacketHashes.containsKey(hex)) return false
            seenPacketHashes[hex] = nowMs
            return true
        }
    }

    fun updatePath(
        destHash: ByteArray,
        nextHop: ByteArray?,
        hops: Int,
        interfaceId: String,
        nowMs: Long = System.currentTimeMillis(),
        preferDirectLocal: Boolean = false,
        randomBlob: ByteArray? = null,
        isPathResponse: Boolean = false,
    ): Boolean {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        val newEntry = synchronized(lock) {
            val existing = paths[hex]
            val maxEmitted = maxAnnounceEmittedByDestHex[hex] ?: 0L
            val shouldReplace = PathSelectionPolicy.shouldAcceptAnnounce(
                existing = existing,
                maxObservedEmittedSec = maxEmitted,
                hops = hops,
                interfaceId = interfaceId,
                preferDirectLocal = preferDirectLocal,
                randomBlob = randomBlob,
                isPathResponse = isPathResponse,
                nowMs = nowMs,
            )
            if (shouldReplace) {
                val baseBlobs = if (existing != null && existing.expiresAtMs > nowMs) existing.randomBlobs else emptyList()
                val mergedBlobs = PathSelectionPolicy.appendRandomBlob(baseBlobs, randomBlob)
                if (randomBlob != null) {
                    val emitted = PathSelectionPolicy.timebaseFromRandomBlob(randomBlob)
                    if (emitted > maxEmitted) maxAnnounceEmittedByDestHex[hex] = emitted
                }
                PathEntry(
                    destHashHex = hex,
                    nextHop = nextHop?.copyOf(),
                    hops = hops,
                    interfaceId = interfaceId,
                    timestampMs = nowMs,
                    expiresAtMs = nowMs + defaultPathTtlMs,
                    isDirectLocal = preferDirectLocal,
                    randomBlobs = mergedBlobs,
                    state = PathState.UNKNOWN,
                ).also { paths[hex] = it }
            } else {
                null
            }
        }
        if (newEntry != null) {
            onPathUpdated?.invoke(hex, newEntry)
            return true
        }
        return false
    }

    fun canImprovePath(
        destHash: ByteArray,
        hops: Int,
        isDirectLocal: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            val existing = paths[hex] ?: return true
            if (existing.expiresAtMs <= nowMs) return true
            if (hops < existing.hops) return true
            if (hops == existing.hops && isDirectLocal && !existing.isDirectLocal) return true
            return false
        }
    }

    fun canAcceptAnnounce(
        destHash: ByteArray,
        hops: Int,
        interfaceId: String,
        isDirectLocal: Boolean,
        randomBlob: ByteArray?,
        isPathResponse: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            return PathSelectionPolicy.shouldAcceptAnnounce(
                existing = paths[hex],
                maxObservedEmittedSec = maxAnnounceEmittedByDestHex[hex] ?: 0L,
                hops = hops,
                interfaceId = interfaceId,
                preferDirectLocal = isDirectLocal,
                randomBlob = randomBlob,
                isPathResponse = isPathResponse,
                nowMs = nowMs,
            )
        }
    }

    /**
     * Records a verified `LRPROOF` path without wiping an existing multi-hop `nextHop`
     * (`RNS/Transport.py:3098-3111`).
     */
    fun recordLinkProofPath(
        destHash: ByteArray,
        hops: Int,
        interfaceId: String,
        nowMs: Long = System.currentTimeMillis(),
        preferDirectLocal: Boolean = false,
    ): Boolean {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        val normalizedHops = hops.coerceAtLeast(1)
        val updated = synchronized(lock) {
            val existing = paths[hex]
            if (normalizedHops <= 1) {
                PathEntry(
                    destHashHex = hex,
                    nextHop = null,
                    hops = 1,
                    interfaceId = interfaceId,
                    timestampMs = nowMs,
                    expiresAtMs = nowMs + defaultPathTtlMs,
                    isDirectLocal = preferDirectLocal,
                    randomBlobs = existing?.randomBlobs.orEmpty(),
                    state = PathState.RESPONSIVE,
                ).also { paths[hex] = it }
            } else if (existing != null && existing.interfaceId == interfaceId && existing.nextHop != null) {
                existing.copy(
                    hops = normalizedHops,
                    timestampMs = nowMs,
                    expiresAtMs = nowMs + defaultPathTtlMs,
                    state = PathState.RESPONSIVE,
                ).also { paths[hex] = it }
            } else {
                null
            }
        }
        if (updated != null) {
            onPathUpdated?.invoke(hex, updated)
            return true
        }
        return false
    }

    fun markPathResponsive(destHash: ByteArray, nowMs: Long = System.currentTimeMillis()): Boolean =
        updatePathState(destHash, PathState.RESPONSIVE, nowMs)

    fun markPathUnresponsive(destHash: ByteArray, nowMs: Long = System.currentTimeMillis()): Boolean =
        updatePathState(destHash, PathState.UNRESPONSIVE, nowMs)

    private fun updatePathState(destHash: ByteArray, state: PathState, nowMs: Long): Boolean {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        val updated = synchronized(lock) {
            val existing = paths[hex] ?: return@synchronized null
            if (existing.expiresAtMs <= nowMs) return@synchronized null
            existing.copy(state = state).also { paths[hex] = it }
        } ?: return false
        onPathUpdated?.invoke(hex, updated)
        return true
    }

    fun invalidatePathsForInterface(interfaceId: String): Int {
        val removedHexes = ArrayList<String>()
        synchronized(lock) {
            val iter = paths.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.value.interfaceId == interfaceId) {
                    removedHexes.add(entry.key)
                    iter.remove()
                }
            }
        }
        for (hex in removedHexes) onPathUpdated?.invoke(hex, null)
        return removedHexes.size
    }

    fun getPath(destHash: ByteArray, nowMs: Long = System.currentTimeMillis()): PathEntry? {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        var expired = false
        val result = synchronized(lock) {
            val entry = paths[hex] ?: return@synchronized null
            if (entry.expiresAtMs <= nowMs) {
                paths.remove(hex)
                expired = true
                null
            } else {
                entry
            }
        }
        if (expired) {
            onPathUpdated?.invoke(hex, null)
        }
        return result
    }

    fun invalidatePath(destHash: ByteArray): PathEntry? {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        val removed = synchronized(lock) {
            paths.remove(hex)
        }
        if (removed != null) {
            onPathUpdated?.invoke(hex, null)
        }
        return removed
    }

    fun hasPath(destHash: ByteArray, nowMs: Long = System.currentTimeMillis()): Boolean =
        getPath(destHash, nowMs) != null

    fun hopsTo(destHash: ByteArray): Int = getPath(destHash)?.hops ?: RnsConstants.PATHFINDER_M

    fun rememberIdentity(destHash: ByteArray, identity: RnsIdentity, ratchetPub32: ByteArray? = null) {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            identitiesByDestHex[hex] = identity
            if (ratchetPub32 != null && ratchetPub32.size == RnsConstants.RATCHET_BYTES) {
                ratchetsByDestHex[hex] = ratchetPub32.copyOf()
            }
        }
    }

    fun recallIdentity(destHash: ByteArray): RnsIdentity? {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            return identitiesByDestHex[hex]
        }
    }

    fun recallRatchet(destHash: ByteArray): ByteArray? {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            return ratchetsByDestHex[hex]?.copyOf()
        }
    }

    fun rememberLinkCost(destHash: ByteArray, linkCost: Double) {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            linkCostByDestHex[hex] = linkCost
        }
    }

    fun recallLinkCost(destHash: ByteArray): Double? {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            return linkCostByDestHex[hex]
        }
    }

    fun rememberLxmfStampCost(destHash: ByteArray, stampCost: Int) {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            lxmfStampCostByDestHex[hex] = stampCost
            lxmfStampCostExactByDestHex[hex] = stampCost.toDouble()
        }
    }

    fun recallLxmfStampCost(destHash: ByteArray): Int? {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            return lxmfStampCostByDestHex[hex]
        }
    }

    fun rememberLxmfStampCostExact(destHash: ByteArray, stampCost: Double) {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            lxmfStampCostExactByDestHex[hex] = stampCost
            lxmfStampCostByDestHex[hex] = kotlin.math.ceil(stampCost).toInt()
        }
    }

    fun recallLxmfStampCostExact(destHash: ByteArray): Double? {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            return lxmfStampCostExactByDestHex[hex] ?: lxmfStampCostByDestHex[hex]?.toDouble()
        }
    }

    fun rememberPropagationStampCost(destHash: ByteArray, stampCost: Int) {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            propagationStampCostByDestHex[hex] = stampCost
            propagationStampCostExactByDestHex[hex] = stampCost.toDouble()
        }
    }

    fun recallPropagationStampCost(destHash: ByteArray): Int? {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            return propagationStampCostByDestHex[hex]
        }
    }

    fun rememberPropagationStampCostExact(destHash: ByteArray, stampCost: Double) {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            propagationStampCostExactByDestHex[hex] = stampCost
            propagationStampCostByDestHex[hex] = kotlin.math.ceil(stampCost).toInt()
        }
    }

    fun recallPropagationStampCostExact(destHash: ByteArray): Double? {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            return propagationStampCostExactByDestHex[hex] ?: propagationStampCostByDestHex[hex]?.toDouble()
        }
    }

    fun rememberPropagationTransferLimitKb(destHash: ByteArray, limitKb: Int) {
        if (limitKb <= 0) return
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            propagationTransferLimitKbByDestHex[hex] = limitKb
        }
    }

    fun recallPropagationTransferLimitKb(destHash: ByteArray): Int? {
        val hex = RelaisCryptoPrimitives.toHexLower(destHash)
        synchronized(lock) {
            return propagationTransferLimitKbByDestHex[hex]
        }
    }

    fun snapshotPaths(): List<PathEntry> = synchronized(lock) { paths.values.toList() }

    fun clear() = synchronized(lock) {
        paths.clear()
        maxAnnounceEmittedByDestHex.clear()
        identitiesByDestHex.clear()
        ratchetsByDestHex.clear()
        linkCostByDestHex.clear()
        lxmfStampCostByDestHex.clear()
        lxmfStampCostExactByDestHex.clear()
        propagationStampCostByDestHex.clear()
        propagationStampCostExactByDestHex.clear()
        propagationTransferLimitKbByDestHex.clear()
        seenPacketHashes.clear()
    }

    companion object {
        const val SHORTER_PATH_HOLD_MS = 15L * 60L * 1000L
        const val DIRECT_LOCAL_HOLD_MS = 15L * 60L * 1000L
    }
}
