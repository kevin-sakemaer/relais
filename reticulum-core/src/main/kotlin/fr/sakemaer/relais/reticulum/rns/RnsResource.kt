package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Sender-side engine for streaming encrypted [RnsLink] `Resource` transfers.
 */
class RnsResourceSender(
    private val link: RnsLink,
    private val payload: ByteArray,
    partSize: Int = link.resourceSdu,
    private val segmentIndex: Int = 1,
    private val totalSegments: Int = 1,
    originalHashOverride: ByteArray? = null,
) {
    private val effectivePartSize = partSize.coerceIn(32, link.resourceSdu)
    private val completion = CompletableDeferred<Boolean>()
    private val firstRequestReceived = CompletableDeferred<Unit>()
    private val lastActivityMs = AtomicLong(System.currentTimeMillis())
    private val cancelled = AtomicBoolean(false)

    val encryptedStream: ByteArray
    val parts: List<ByteArray>
    val randomHash: ByteArray
    val resourceHash: ByteArray
    val originalHash: ByteArray
    val expectedProof: ByteArray
    private val partHashes: List<ByteArray>
    private var receiverMinConsecutiveHeight = 0
    private val sentPartFlags: BooleanArray
    private var uniqueSentParts = 0
    private var lastReportedFraction = -1f
    @Volatile private var activeOnProgress: ((Float) -> Unit)? = null

    init {
        val streamSalt = RelaisCryptoPrimitives.randomBytes(RnsResourceConstants.RANDOM_HASH_SIZE)
        val plainStream = ByteArray(RnsResourceConstants.RANDOM_HASH_SIZE + payload.size).apply {
            System.arraycopy(streamSalt, 0, this, 0, RnsResourceConstants.RANDOM_HASH_SIZE)
            System.arraycopy(payload, 0, this, RnsResourceConstants.RANDOM_HASH_SIZE, payload.size)
        }
        encryptedStream = link.encryptBytes(plainStream)
            ?: error("RnsResourceSender requires an active RnsLink with derived session key")

        val splitParts = ArrayList<ByteArray>()
        var offset = 0
        while (offset < encryptedStream.size) {
            val end = minOf(offset + effectivePartSize, encryptedStream.size)
            splitParts.add(encryptedStream.copyOfRange(offset, end))
            offset = end
        }
        parts = splitParts

        var chosenRandom: ByteArray
        var chosenResHash: ByteArray
        var chosenProof: ByteArray
        var chosenMapHashes: ArrayList<ByteArray>

        while (true) {
            chosenRandom = RelaisCryptoPrimitives.randomBytes(RnsResourceConstants.RANDOM_HASH_SIZE)
            val hashInput = ByteArray(payload.size + chosenRandom.size).apply {
                System.arraycopy(payload, 0, this, 0, payload.size)
                System.arraycopy(chosenRandom, 0, this, payload.size, chosenRandom.size)
            }
            chosenResHash = RelaisCryptoPrimitives.sha256(hashInput)
            val proofInput = ByteArray(payload.size + chosenResHash.size).apply {
                System.arraycopy(payload, 0, this, 0, payload.size)
                System.arraycopy(chosenResHash, 0, this, payload.size, chosenResHash.size)
            }
            chosenProof = RelaisCryptoPrimitives.sha256(proofInput)

            chosenMapHashes = ArrayList(parts.size)
            val guardWindow = ArrayDeque<String>(RnsResourceConstants.COLLISION_GUARD_SIZE + 1)
            val guardSet = HashSet<String>(RnsResourceConstants.COLLISION_GUARD_SIZE + 1)
            var collision = false
            for (part in parts) {
                val mh = computeMapHash(part, chosenRandom)
                val mhKey = RelaisCryptoPrimitives.toHexLower(mh)
                if (!guardSet.add(mhKey)) {
                    collision = true
                    break
                }
                guardWindow.addLast(mhKey)
                if (guardWindow.size > RnsResourceConstants.COLLISION_GUARD_SIZE) {
                    guardSet.remove(guardWindow.removeFirst())
                }
                chosenMapHashes.add(mh)
            }
            if (!collision) break
        }

        randomHash = chosenRandom
        resourceHash = chosenResHash
        originalHash = originalHashOverride?.copyOf() ?: chosenResHash
        expectedProof = chosenProof
        partHashes = chosenMapHashes
        sentPartFlags = BooleanArray(parts.size)
    }

    private fun reportProgress(fraction: Float, force: Boolean = false) {
        val cb = activeOnProgress ?: return
        synchronized(sentPartFlags) {
            val clamped = fraction.coerceIn(0f, 1f)
            if (clamped < lastReportedFraction) return
            if (!force && lastReportedFraction >= 0f && clamped - lastReportedFraction < 0.01f) return
            lastReportedFraction = clamped
            cb(clamped)
        }
    }

    private fun markPartSent(idx: Int) = synchronized(sentPartFlags) {
        if (idx in sentPartFlags.indices && !sentPartFlags[idx]) {
            sentPartFlags[idx] = true
            uniqueSentParts++
            val scaled = (uniqueSentParts.toFloat() / parts.size.coerceAtLeast(1).toFloat() * 0.98f)
                .coerceIn(0.01f, 0.98f)
            reportProgress(scaled)
        }
    }

    suspend fun send(
        timeoutMs: Long = 60_000L,
        inactivityTimeoutMs: Long = 20_000L,
        onProgress: ((Float) -> Unit)? = null,
    ): Boolean {
        if (link.state != RnsLink.State.ACTIVE) return false
        activeOnProgress = onProgress
        synchronized(sentPartFlags) { lastReportedFraction = -1f }
        val previousHandler = link.onResourcePacket
        val previousClosed = link.onClosed
        link.onResourcePacket = { ctx, data ->
            lastActivityMs.set(System.currentTimeMillis())
            when (ctx) {
                RnsConstants.CONTEXT_RESOURCE_REQ -> handleRequest(data)
                RnsConstants.CONTEXT_RESOURCE_PRF -> handleProof(data)
                RnsConstants.CONTEXT_RESOURCE_RCL,
                RnsConstants.CONTEXT_RESOURCE_ICL -> completion.complete(false)
                else -> previousHandler?.invoke(ctx, data)
            }
        }
        link.onClosed = {
            completion.complete(false)
            previousClosed?.invoke()
        }
        try {
            val initialCount = minOf(RnsResourceConstants.HASHMAP_MAX_LEN, partHashes.size)
            val initialHashmap = ByteArrayOutputStream(initialCount * RnsResourceConstants.MAPHASH_LEN).apply {
                for (i in 0 until initialCount) write(partHashes[i])
            }.toByteArray()

            val advFlags = RnsResourceConstants.FLAG_ENCRYPTED or
                (if (totalSegments > 1) RnsResourceConstants.FLAG_SPLIT else 0)
            val adv = linkedMapOf<String, Any?>(
                "t" to encryptedStream.size.toLong(),
                "d" to payload.size.toLong(),
                "n" to parts.size.toLong(),
                "h" to resourceHash,
                "r" to randomHash,
                "o" to originalHash,
                "i" to segmentIndex.toLong(),
                "l" to totalSegments.toLong(),
                "q" to null,
                "f" to advFlags.toLong(),
                "m" to initialHashmap,
            )
            var packedAdv = MinimalMsgPack.pack(adv)
            if (packedAdv.size > link.mdu) {
                adv["m"] = ByteArray(0)
                packedAdv = MinimalMsgPack.pack(adv)
            }
            lastActivityMs.set(System.currentTimeMillis())
            reportProgress(0f, force = true)
            if (!link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_ADV, packedAdv)) {
                return false
            }

            val hardDeadline = System.currentTimeMillis() + timeoutMs
            var advAttempt = 0
            while (!firstRequestReceived.isCompleted && !completion.isCompleted &&
                advAttempt < RnsResourceConstants.MAX_ADV_RETRIES
            ) {
                if (link.state != RnsLink.State.ACTIVE) return false
                val remaining = hardDeadline - System.currentTimeMillis()
                if (remaining <= 0L) return false
                val retryWait = minOf(RnsResourceConstants.computeAdvRetryDelayMs(link.rttSeconds, advAttempt), remaining)
                withTimeoutOrNull(retryWait) { firstRequestReceived.await() }
                if (!firstRequestReceived.isCompleted && !completion.isCompleted && link.state == RnsLink.State.ACTIVE) {
                    advAttempt++
                    lastActivityMs.set(System.currentTimeMillis())
                    link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_ADV, packedAdv)
                }
            }

            while (!completion.isCompleted) {
                if (link.state != RnsLink.State.ACTIVE) return false
                val now = System.currentTimeMillis()
                val idleMs = now - lastActivityMs.get()
                if (idleMs > inactivityTimeoutMs || now > hardDeadline) {
                    return false
                }
                val slice = minOf(500L, hardDeadline - now, inactivityTimeoutMs - idleMs).coerceAtLeast(1L)
                withTimeoutOrNull(slice) { completion.await() }
            }
            return completion.await()
        } catch (ce: CancellationException) {
            cancelled.set(true)
            completion.complete(false)
            withContext(NonCancellable) {
                if (link.state == RnsLink.State.ACTIVE) runCatching { link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_ICL, resourceHash) }
            }
            throw ce
        } finally {
            activeOnProgress = null
            link.onResourcePacket = previousHandler
            link.onClosed = previousClosed
        }
    }

    private suspend fun handleRequest(plaintext: ByteArray) {
        if (cancelled.get() || completion.isCompleted || plaintext.size < 1 + 32) return
        val flag = plaintext[0].toInt() and 0xFF
        val hashmapIsEmpty = flag == RnsResourceConstants.HASHMAP_IS_EMPTY
        val wantsMoreHashmap = flag == RnsResourceConstants.HASHMAP_IS_EXHAUSTED || hashmapIsEmpty

        var pos = 1
        val lastMapHashFromReq = if (flag == RnsResourceConstants.HASHMAP_IS_EXHAUSTED) {
            if (plaintext.size < 1 + RnsResourceConstants.MAPHASH_LEN + 32) return
            plaintext.copyOfRange(1, 1 + RnsResourceConstants.MAPHASH_LEN).also { pos += RnsResourceConstants.MAPHASH_LEN }
        } else {
            null
        }
        if (pos + 32 > plaintext.size) return
        val reqHash = plaintext.copyOfRange(pos, pos + 32)
        if (!reqHash.contentEquals(resourceHash)) return
        firstRequestReceived.complete(Unit)
        pos += 32

        val searchStart = receiverMinConsecutiveHeight
        val searchEnd = minOf(searchStart + RnsResourceConstants.COLLISION_GUARD_SIZE, parts.size)
        val indices = ArrayList<Int>()
        while (pos + RnsResourceConstants.MAPHASH_LEN <= plaintext.size) {
            val h = plaintext.copyOfRange(pos, pos + RnsResourceConstants.MAPHASH_LEN)
            pos += RnsResourceConstants.MAPHASH_LEN
            var idx = -1
            for (i in searchStart until searchEnd) {
                if (partHashes[i].contentEquals(h)) {
                    idx = i
                    break
                }
            }
            if (idx < 0) {
                idx = partHashes.indexOfFirst { it.contentEquals(h) }
            }
            if (idx >= 0) indices.add(idx)
        }

        var sentInBatch = 0
        for (idx in indices) {
            if (cancelled.get() || completion.isCompleted || link.state != RnsLink.State.ACTIVE) return
            if (link.sendRaw(RnsConstants.CONTEXT_RESOURCE, parts[idx])) {
                markPartSent(idx)
            }
            sentInBatch++
            if (sentInBatch <= 2 || sentInBatch % 16 == 0) {
                yield()
            }
        }

        if (wantsMoreHashmap) {
            val segment = if (hashmapIsEmpty) {
                0
            } else {
                var partIdx = searchStart
                var found = -1
                for (i in searchStart until minOf(searchStart + RnsResourceConstants.COLLISION_GUARD_SIZE, partHashes.size)) {
                    partIdx++
                    if (partHashes[i].contentEquals(lastMapHashFromReq)) {
                        found = partIdx
                        break
                    }
                }
                if (found < 0) {
                    val fullIdx = partHashes.indexOfFirst { it.contentEquals(lastMapHashFromReq) }
                    if (fullIdx < 0) return
                    found = fullIdx + 1
                }
                receiverMinConsecutiveHeight = maxOf(found - 1 - RnsResourceConstants.WINDOW_FAST, 0)
                found / RnsResourceConstants.HASHMAP_MAX_LEN
            }

            val hStart = segment * RnsResourceConstants.HASHMAP_MAX_LEN
            val hEnd = minOf((segment + 1) * RnsResourceConstants.HASHMAP_MAX_LEN, partHashes.size)
            if (hStart < hEnd) {
                val sliceBytes = ByteArrayOutputStream((hEnd - hStart) * RnsResourceConstants.MAPHASH_LEN).apply {
                    for (i in hStart until hEnd) write(partHashes[i])
                }.toByteArray()
                val hmuPacked = MinimalMsgPack.pack(listOf<Any>(segment.toLong(), sliceBytes))
                val hmu = ByteArray(resourceHash.size + hmuPacked.size).apply {
                    System.arraycopy(resourceHash, 0, this, 0, resourceHash.size)
                    System.arraycopy(hmuPacked, 0, this, resourceHash.size, hmuPacked.size)
                }
                link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_HMU, hmu)
            }
        }
    }

    private fun handleProof(proofData: ByteArray) {
        if (proofData.size < 64) return
        val rHash = proofData.copyOfRange(0, 32)
        val proof = proofData.copyOfRange(32, 64)
        if (rHash.contentEquals(resourceHash) &&
            RelaisCryptoPrimitives.constantTimeEquals(proof, expectedProof)
        ) {
            reportProgress(1f, force = true)
            completion.complete(true)
        }
    }

    companion object {
        fun computeTransferTimeoutMs(payloadBytes: Int): Long =
            maxOf(60_000L, (payloadBytes.toLong() / 16_384L) * 1_000L).coerceAtMost(15 * 60_000L)

        suspend fun sendAll(
            link: RnsLink,
            payload: ByteArray,
            partSize: Int = link.resourceSdu,
            maxSegmentBytes: Int = RnsResourceConstants.MAX_SEGMENT_BYTES,
            timeoutMs: Long = computeTransferTimeoutMs(payload.size),
            inactivityTimeoutMs: Long = 20_000L,
            onProgress: ((Float) -> Unit)? = null,
        ): Boolean {
            if (payload.size <= maxSegmentBytes || maxSegmentBytes <= 0) {
                return RnsResourceSender(link, payload, partSize).send(timeoutMs, inactivityTimeoutMs, onProgress)
            }
            val progressLock = Any()
            var maxReported = -1f
            val emitOverall: ((Float) -> Unit)? = onProgress?.let { cb ->
                { v -> synchronized(progressLock) { val c = v.coerceIn(0f, 1f); if (c > maxReported) { maxReported = c; cb(c) } } }
            }
            emitOverall?.invoke(0f)
            val total = (payload.size + maxSegmentBytes - 1) / maxSegmentBytes
            val deadline = System.currentTimeMillis() + timeoutMs
            var origHash: ByteArray? = null
            for (idx in 0 until total) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) return false
                val start = idx * maxSegmentBytes
                val end = minOf(start + maxSegmentBytes, payload.size)
                val segSender = RnsResourceSender(
                    link = link,
                    payload = payload.copyOfRange(start, end),
                    partSize = partSize,
                    segmentIndex = idx + 1,
                    totalSegments = total,
                    originalHashOverride = origHash,
                )
                if (idx == 0) origHash = segSender.resourceHash
                val segProgress: ((Float) -> Unit)? = emitOverall?.let { emit ->
                    { segP ->
                        val overall = (start.toDouble() + (end - start).toDouble() * segP.coerceIn(0f, 1f)) /
                            payload.size.toDouble().coerceAtLeast(1.0)
                        emit(overall.toFloat())
                    }
                }
                if (!segSender.send(timeoutMs = remaining, inactivityTimeoutMs = inactivityTimeoutMs, onProgress = segProgress)) {
                    return false
                }
            }
            emitOverall?.invoke(1f)
            return true
        }

        internal fun computeMapHash(part: ByteArray, randomHash: ByteArray): ByteArray {
            val buf = ByteArray(part.size + randomHash.size)
            System.arraycopy(part, 0, buf, 0, part.size)
            System.arraycopy(randomHash, 0, buf, part.size, randomHash.size)
            return RelaisCryptoPrimitives.sha256(buf).copyOfRange(0, RnsResourceConstants.MAPHASH_LEN)
        }
    }
}
