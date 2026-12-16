package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Receiver-side assembler for incoming [RnsResourceSender] / official RNS `Resource` transfers.
 * Supports encrypted, bzip2-compressed, deferred-HMU, metadata-carrying, and split multi-segment transfers,
 * with packet-loss retry watchdog recovery and optional disk-backed multi-segment spooling.
 */
class RnsResourceReceiver(
    private val link: RnsLink,
    private val spoolDir: File? = null,
    private val onCompletedFile: (suspend (resourceHash: ByteArray, file: File) -> Unit)? = null,
    private val onSplitFirstSegmentCheck: ((firstSegmentBytes: ByteArray) -> Boolean)? = null,
    private val onCompleted: suspend (resourceHash: ByteArray, data: ByteArray) -> Unit,
) {
    @Volatile
    var onLog: ((String) -> Unit)? = null

    private val stateMutex = Mutex()
    private var currentHash: ByteArray? = null
    private var currentRandomHash: ByteArray? = null
    private var originalHash: ByteArray? = null
    private var segmentIndex: Int = 1
    private var totalSegments: Int = 1
    private var totalParts: Int = 0
    private var flags: Int = 0
    private var hashmapEntries: Array<ByteArray?> = emptyArray()
    private var hashmapHeight: Int = 0
    private var receivedParts: Array<ByteArray?> = emptyArray()
    private var receivedCount: Int = 0
    private var consecutiveHeight: Int = 0
    private var outstandingParts: Int = 0
    private var waitingForHmu: Boolean = false
    private var retriesLeft: Int = MAX_RETRIES
    private var currentWindow: Int = RnsResourceConstants.RECEIVER_WINDOW
    private var lastActivityMs: Long = 0L
    private var watchdogJob: Job? = null

    private val memoryCollector = RnsResourceFileStream.InMemorySplitCollector(onLog)
    private val fileAssembler = spoolDir?.let { RnsResourceFileStream.SplitFileAssembler(it, onLog = onLog) }
    private val rejectedOrigKeys = HashSet<String>()

    fun cancel() {
        watchdogJob?.cancel()
        watchdogJob = null
        currentHash = null
        fileAssembler?.cleanupAll()
    }

    suspend fun handlePacket(context: Int, payload: ByteArray) {
        when (context) {
            RnsConstants.CONTEXT_RESOURCE_ADV -> handleAdvertisement(payload)
            RnsConstants.CONTEXT_RESOURCE_HMU -> handleHashmapUpdate(payload)
            RnsConstants.CONTEXT_RESOURCE -> handleResourcePart(payload)
            RnsConstants.CONTEXT_RESOURCE_ICL -> handleInitiatorCancel(payload)
        }
    }

    private suspend fun handleAdvertisement(payload: ByteArray) {
        val map = runCatching { MinimalMsgPack.unpack(payload) }.getOrNull() as? Map<*, *> ?: return
        val hash = map["h"] as? ByteArray ?: return
        val rnd = map["r"] as? ByteArray ?: return
        val orig = (map["o"] as? ByteArray) ?: hash
        val numParts = (map["n"] as? Number)?.toInt() ?: return
        val segIdx = ((map["i"] as? Number)?.toInt() ?: 1).coerceAtLeast(1)
        val segTotal = ((map["l"] as? Number)?.toInt() ?: 1).coerceAtLeast(1)
        val advFlags = (map["f"] as? Number)?.toInt() ?: RnsResourceConstants.FLAG_ENCRYPTED
        val hashmapBytes = map["m"] as? ByteArray ?: ByteArray(0)
        if (numParts <= 0 || numParts > MAX_PARTS_PER_SEGMENT) return

        var reqToSend: ByteArray? = null
        var cancelHash: ByteArray? = null
        var needWatchdog = false
        stateMutex.withLock {
            val origKey = RelaisCryptoPrimitives.toHexLower(orig)
            if (segTotal > 1 && origKey in rejectedOrigKeys) {
                cancelHash = hash
                return@withLock
            }
            val active = currentHash
            if (active != null && active.contentEquals(hash)) {
                lastActivityMs = System.currentTimeMillis()
                if (receivedCount == 0 && !waitingForHmu) {
                    reqToSend = buildNextRequestLocked()
                }
                return@withLock
            }

            currentHash = hash
            currentRandomHash = rnd
            originalHash = orig
            segmentIndex = segIdx
            totalSegments = segTotal
            totalParts = numParts
            flags = advFlags
            hashmapEntries = arrayOfNulls(numParts)
            hashmapHeight = 0
            receivedParts = arrayOfNulls(numParts)
            receivedCount = 0
            consecutiveHeight = 0
            outstandingParts = 0
            waitingForHmu = false
            retriesLeft = MAX_RETRIES
            val maxWin = if (link.rttSeconds <= RnsResourceConstants.FAST_LINK_RTT_THRESHOLD_SEC) {
                RnsResourceConstants.WINDOW_FAST
            } else {
                RnsResourceConstants.WINDOW_SLOW_MAX
            }
            currentWindow = if (segIdx <= 1) {
                RnsResourceConstants.RECEIVER_WINDOW.coerceAtMost(maxWin)
            } else {
                currentWindow.coerceIn(RnsResourceConstants.WINDOW_MIN, maxWin)
            }
            lastActivityMs = System.currentTimeMillis()

            val count = minOf(numParts, hashmapBytes.size / RnsResourceConstants.MAPHASH_LEN)
            for (i in 0 until count) {
                hashmapEntries[i] = hashmapBytes.copyOfRange(
                    i * RnsResourceConstants.MAPHASH_LEN,
                    (i + 1) * RnsResourceConstants.MAPHASH_LEN,
                )
                hashmapHeight++
            }
            onLog?.invoke(
                "RX resource adv h=${shortHex(hash)} parts=$numParts flags=0x${advFlags.toString(16)} seg=$segIdx/$segTotal hmu=$count",
            )
            reqToSend = buildNextRequestLocked()
            needWatchdog = watchdogJob?.isActive != true
        }
        cancelHash?.let {
            runCatching { link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_RCL, it) }
            return
        }
        if (needWatchdog) startWatchdog()
        reqToSend?.let { link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_REQ, it) }
    }

    private suspend fun handleHashmapUpdate(payload: ByteArray) {
        var reqToSend: ByteArray? = null
        stateMutex.withLock {
            val resHash = currentHash ?: return
            if (payload.size <= 32) return
            if (!payload.copyOfRange(0, 32).contentEquals(resHash)) return
            val update = runCatching {
                MinimalMsgPack.unpack(payload, 32, payload.size - 32)
            }.getOrNull() as? List<*> ?: return
            val segment = (update.getOrNull(0) as? Number)?.toInt() ?: return
            val bytes = update.getOrNull(1) as? ByteArray ?: return
            if (segment < 0) return
            val segStart = segment * RnsResourceConstants.HASHMAP_MAX_LEN
            val count = bytes.size / RnsResourceConstants.MAPHASH_LEN
            if (count == 0 && segment != 0) {
                onLog?.invoke("Invalid empty HMU for non-zero segment=$segment; cancelling")
                clearActiveTransferLocked()
                return
            }
            for (i in 0 until count) {
                val idx = segStart + i
                if (idx in hashmapEntries.indices && hashmapEntries[idx] == null) {
                    hashmapEntries[idx] = bytes.copyOfRange(
                        i * RnsResourceConstants.MAPHASH_LEN,
                        (i + 1) * RnsResourceConstants.MAPHASH_LEN,
                    )
                    hashmapHeight++
                }
            }
            waitingForHmu = false
            retriesLeft = MAX_RETRIES
            lastActivityMs = System.currentTimeMillis()
            if (outstandingParts == 0 && consecutiveHeight < totalParts) {
                currentWindow = RnsResourceConstants.computeNextWindow(currentWindow, link.rttSeconds, hadTimeout = false)
            }
            reqToSend = buildNextRequestLocked()
        }
        reqToSend?.let { link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_REQ, it) }
    }

    private suspend fun handleResourcePart(payload: ByteArray) {
        var reqToSend: ByteArray? = null
        var proofToSend: ByteArray? = null
        var cancelToSend: ByteArray? = null
        var completedDelivery: Pair<ByteArray, ByteArray>? = null
        var completedFileDelivery: Pair<ByteArray, File>? = null

        stateMutex.withLock {
            val rnd = currentRandomHash ?: return
            val resHash = currentHash ?: return
            val mapHash = RnsResourceSender.computeMapHash(payload, rnd)
            val matchedIdx = findMatchingPartIndexLocked(mapHash) ?: return

            receivedParts[matchedIdx] = payload.copyOf()
            receivedCount++
            if (outstandingParts > 0) outstandingParts--
            retriesLeft = MAX_RETRIES
            lastActivityMs = System.currentTimeMillis()
            while (consecutiveHeight < totalParts && receivedParts[consecutiveHeight] != null) {
                consecutiveHeight++
            }

            if (receivedCount >= totalParts && receivedParts.all { it != null }) {
                val unpacked = RnsResourceDecompressor.unpackAndVerifySegment(
                    link = link,
                    receivedParts = receivedParts,
                    resHash = resHash,
                    rnd = rnd,
                    flags = flags,
                    segmentIndex = segmentIndex,
                    onLog = onLog,
                )
                if (unpacked == null) {
                    clearActiveTransferLocked()
                } else {
                    val orig = originalHash ?: resHash
                    val origKey = RelaisCryptoPrimitives.toHexLower(orig)
                    val segIdx = segmentIndex
                    val segTotal = totalSegments
                    clearActiveTransferLocked()
                    if (segTotal > 1 && segIdx == 1 && onSplitFirstSegmentCheck?.invoke(unpacked.payloadBytes) == false) {
                        rejectedOrigKeys.add(origKey)
                        fileAssembler?.abort(origKey)
                        cancelToSend = resHash
                    } else if (segTotal > 1 && fileAssembler != null && onCompletedFile != null) {
                        when (val appended = fileAssembler.appendSegment(orig, segIdx, segTotal, unpacked.payloadBytes)) {
                            RnsResourceFileStream.SplitFileAssembler.AppendResult.Aborted -> {
                                rejectedOrigKeys.add(origKey)
                                cancelToSend = resHash
                            }
                            RnsResourceFileStream.SplitFileAssembler.AppendResult.Pending -> {
                                proofToSend = unpacked.proofPacketData
                            }
                            is RnsResourceFileStream.SplitFileAssembler.AppendResult.Completed -> {
                                proofToSend = unpacked.proofPacketData
                                completedFileDelivery = appended.origHash to appended.file
                            }
                        }
                    } else {
                        proofToSend = unpacked.proofPacketData
                        completedDelivery = memoryCollector.collect(orig, segIdx, segTotal, unpacked.payloadBytes)
                    }
                }
            } else if (outstandingParts == 0 && !waitingForHmu && consecutiveHeight < totalParts) {
                currentWindow = RnsResourceConstants.computeNextWindow(currentWindow, link.rttSeconds, hadTimeout = false)
                reqToSend = buildNextRequestLocked()
            }
        }

        if (reqToSend != null) link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_REQ, reqToSend!!)
        if (cancelToSend != null) runCatching { link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_RCL, cancelToSend!!) }
        if (proofToSend != null) link.sendProof(RnsConstants.CONTEXT_RESOURCE_PRF, proofToSend!!)
        if (completedFileDelivery != null && onCompletedFile != null) {
            onCompletedFile.invoke(completedFileDelivery!!.first, completedFileDelivery!!.second)
        }
        if (completedDelivery != null) onCompleted(completedDelivery!!.first, completedDelivery!!.second)
    }

    private fun findMatchingPartIndexLocked(mapHash: ByteArray): Int? {
        val guardEnd = minOf(consecutiveHeight + RnsResourceConstants.COLLISION_GUARD_SIZE, totalParts)
        for (i in consecutiveHeight until guardEnd) {
            val expected = hashmapEntries[i]
            if (expected != null && expected.contentEquals(mapHash) && receivedParts[i] == null) return i
        }
        for (i in 0 until totalParts) {
            val expected = hashmapEntries[i]
            if (expected != null && expected.contentEquals(mapHash) && receivedParts[i] == null) return i
        }
        return null
    }

    private suspend fun handleInitiatorCancel(payload: ByteArray) {
        stateMutex.withLock {
            val resHash = currentHash ?: return
            if (payload.size >= 32 && payload.copyOfRange(0, 32).contentEquals(resHash)) {
                onLog?.invoke("Initiator cancelled resource ${shortHex(resHash)}")
                clearActiveTransferLocked()
            }
        }
    }

    private fun buildNextRequestLocked(): ByteArray? {
        val hash = currentHash ?: return null
        if (waitingForHmu || consecutiveHeight >= totalParts) return null
        if (hashmapEntries.getOrNull(0) == null) {
            waitingForHmu = true
            return byteArrayOf(RnsResourceConstants.HASHMAP_IS_EMPTY.toByte()) + hash
        }

        val toRequest = ArrayList<ByteArray>(currentWindow)
        var hmuExhausted = false
        var cursor = consecutiveHeight
        while (cursor < totalParts && toRequest.size < currentWindow) {
            if (receivedParts[cursor] == null) {
                val mh = hashmapEntries[cursor]
                if (mh == null) {
                    hmuExhausted = true
                    break
                }
                toRequest.add(mh)
            }
            cursor++
        }
        outstandingParts = toRequest.size

        if (hmuExhausted) {
            val lastMapHash = hashmapEntries.getOrNull((hashmapHeight - 1).coerceAtLeast(0))
            waitingForHmu = true
            if (lastMapHash == null) return byteArrayOf(RnsResourceConstants.HASHMAP_IS_EMPTY.toByte()) + hash
            return ByteArrayOutputStream(1 + RnsResourceConstants.MAPHASH_LEN + 32 + toRequest.size * RnsResourceConstants.MAPHASH_LEN).apply {
                write(RnsResourceConstants.HASHMAP_IS_EXHAUSTED)
                write(lastMapHash)
                write(hash)
                for (mh in toRequest) write(mh)
            }.toByteArray()
        }

        if (toRequest.isEmpty()) return null
        return ByteArrayOutputStream(1 + 32 + toRequest.size * RnsResourceConstants.MAPHASH_LEN).apply {
            write(RnsResourceConstants.HASHMAP_IS_NOT_EXHAUSTED)
            write(hash)
            for (mh in toRequest) write(mh)
        }.toByteArray()
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = link.transport.launchLinkTask {
            while (isActive && link.state != RnsLink.State.CLOSED) {
                delay(300L)
                var retryReq: ByteArray? = null
                var cancelHash: ByteArray? = null
                var shouldStop = false
                stateMutex.withLock {
                    val activeHash = currentHash
                    if (activeHash == null) {
                        shouldStop = true
                    } else {
                        val retryAfterMs = (link.rttSeconds * 4_000.0).toLong().coerceIn(800L, 5_000L)
                        if (System.currentTimeMillis() - lastActivityMs >= retryAfterMs) {
                            if (retriesLeft > 0) {
                                retriesLeft--
                                waitingForHmu = false
                                currentWindow = RnsResourceConstants.computeNextWindow(currentWindow, link.rttSeconds, hadTimeout = true)
                                lastActivityMs = System.currentTimeMillis()
                                retryReq = buildNextRequestLocked()
                                onLog?.invoke(
                                    "Resource retry h=${shortHex(activeHash)} left=$retriesLeft h=$consecutiveHeight/$totalParts",
                                )
                            } else {
                                onLog?.invoke("Resource receive timed out h=${shortHex(activeHash)}")
                                cancelHash = activeHash.copyOf()
                                clearActiveTransferLocked()
                                shouldStop = true
                            }
                        }
                    }
                }
                if (retryReq != null && link.state == RnsLink.State.ACTIVE) {
                    link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_REQ, retryReq!!)
                }
                if (cancelHash != null && link.state == RnsLink.State.ACTIVE) {
                    runCatching { link.sendEncrypted(RnsConstants.CONTEXT_RESOURCE_RCL, cancelHash!!) }
                }
                if (shouldStop) break
            }
        }
    }

    private fun clearActiveTransferLocked() {
        currentHash = null
        currentRandomHash = null
        originalHash = null
        hashmapEntries = emptyArray()
        receivedParts = emptyArray()
        hashmapHeight = 0
        receivedCount = 0
        consecutiveHeight = 0
        outstandingParts = 0
        waitingForHmu = false
        watchdogJob?.cancel()
        watchdogJob = null
    }

    private fun shortHex(bytes: ByteArray): String = RelaisCryptoPrimitives.toHexLower(bytes).take(8)

    private companion object {
        const val MAX_RETRIES = 16
        const val MAX_PARTS_PER_SEGMENT = 32_768
    }
}
