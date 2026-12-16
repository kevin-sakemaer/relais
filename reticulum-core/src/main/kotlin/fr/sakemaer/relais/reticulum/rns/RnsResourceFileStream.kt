package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.UUID

/**
 * File-backed split-resource streaming helpers allowing up to 1 GiB+ transfers
 * while keeping at most one resource segment (`MAX_SEGMENT_BYTES`, < 1 MiB) in heap memory.
 */
object RnsResourceFileStream {

    private const val MIN_FREE_HEADROOM_BYTES = 64L * 1024L * 1024L

    fun computeTransferTimeoutMs(payloadBytes: Long): Long =
        maxOf(60_000L, (payloadBytes / 16_384L) * 1_000L).coerceAtMost(2L * 60L * 60_000L)

    suspend fun sendAllFromFile(
        link: RnsLink,
        file: File,
        partSize: Int = link.resourceSdu,
        maxSegmentBytes: Int = RnsResourceConstants.MAX_SEGMENT_BYTES,
        timeoutMs: Long = computeTransferTimeoutMs(file.length()),
        inactivityTimeoutMs: Long = 20_000L,
        onProgress: ((Float) -> Unit)? = null,
    ): Boolean {
        val totalSize = file.length()
        if (totalSize <= 0L) return false
        val segCap = if (maxSegmentBytes > 0) maxSegmentBytes else totalSize.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (totalSize <= segCap.toLong()) {
            val single = RandomAccessFile(file, "r").use { raf ->
                ByteArray(totalSize.toInt()).also { raf.readFully(it) }
            }
            return RnsResourceSender(link, single, partSize).send(timeoutMs, inactivityTimeoutMs, onProgress)
        }
        val progressLock = Any()
        var maxReported = -1f
        val emitOverall: ((Float) -> Unit)? = onProgress?.let { cb ->
            { v -> synchronized(progressLock) { val c = v.coerceIn(0f, 1f); if (c > maxReported) { maxReported = c; cb(c) } } }
        }
        emitOverall?.invoke(0f)
        val totalSegments = ((totalSize + segCap.toLong() - 1L) / segCap.toLong()).toInt()
        val deadline = System.currentTimeMillis() + timeoutMs
        var origHash: ByteArray? = null
        RandomAccessFile(file, "r").use { raf ->
            for (idx in 0 until totalSegments) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) return false
                val start = idx.toLong() * segCap.toLong()
                val segLen = minOf(segCap.toLong(), totalSize - start).toInt()
                val segBuf = ByteArray(segLen)
                raf.seek(start)
                raf.readFully(segBuf)
                val segSender = RnsResourceSender(
                    link = link,
                    payload = segBuf,
                    partSize = partSize,
                    segmentIndex = idx + 1,
                    totalSegments = totalSegments,
                    originalHashOverride = origHash,
                )
                if (idx == 0) origHash = segSender.resourceHash
                val segProgress: ((Float) -> Unit)? = emitOverall?.let { emit ->
                    { segP ->
                        val overall = (start.toDouble() + segLen.toDouble() * segP.coerceIn(0f, 1f)) /
                            totalSize.toDouble().coerceAtLeast(1.0)
                        emit(overall.toFloat())
                    }
                }
                if (!segSender.send(timeoutMs = remaining, inactivityTimeoutMs = inactivityTimeoutMs, onProgress = segProgress)) {
                    return false
                }
            }
        }
        emitOverall?.invoke(1f)
        return true
    }

    internal class InMemorySplitCollector(
        private val onLog: ((String) -> Unit)? = null,
    ) {
        private val segmentBuffers = LinkedHashMap<String, Array<ByteArray?>>()
        private val segmentByteTotals = LinkedHashMap<String, Long>()

        fun collect(origHash: ByteArray, segIdx: Int, segTotal: Int, segmentData: ByteArray): Pair<ByteArray, ByteArray>? {
            if (segTotal <= 1) return origHash to segmentData
            if (segIdx !in 1..segTotal) return null
            val origKey = RelaisCryptoPrimitives.toHexLower(origHash)
            val slots = segmentBuffers.getOrPut(origKey) { arrayOfNulls(segTotal) }
            val slotIdx = segIdx - 1
            if (slotIdx !in slots.indices) return null
            val replacedLen = slots[slotIdx]?.size?.toLong() ?: 0L
            val prevTotal = (segmentByteTotals[origKey] ?: 0L) - replacedLen
            if (prevTotal + segmentData.size.toLong() > RnsResourceConstants.MAX_SPLIT_TOTAL_BYTES.toLong()) {
                segmentBuffers.remove(origKey); segmentByteTotals.remove(origKey)
                onLog?.invoke("Split resource exceeded max size orig=${origKey.take(8)}")
                return null
            }
            slots[slotIdx] = segmentData
            segmentByteTotals[origKey] = prevTotal + segmentData.size.toLong()
            if (slots.any { it == null }) return null
            segmentBuffers.remove(origKey)
            val combinedLen = (segmentByteTotals.remove(origKey) ?: slots.sumOf { it?.size?.toLong() ?: 0L }).toInt()
            val combined = ByteArray(combinedLen)
            var pos = 0
            for (i in slots.indices) {
                val chunk = slots[i] ?: continue
                System.arraycopy(chunk, 0, combined, pos, chunk.size)
                pos += chunk.size; slots[i] = null
            }
            return origHash to combined
        }
    }

    class SplitFileAssembler(
        private val spoolDir: File,
        private val maxTotalBytes: Long = RnsResourceConstants.MAX_SPLIT_TOTAL_BYTES.toLong(),
        private val minFreeHeadroomBytes: Long = MIN_FREE_HEADROOM_BYTES,
        private val onLog: ((String) -> Unit)? = null,
    ) {
        sealed interface AppendResult {
            data object Pending : AppendResult
            data object Aborted : AppendResult
            data class Completed(val origHash: ByteArray, val file: File) : AppendResult
        }

        private class AssemblyState(val totalSegments: Int, val sequentialFile: File) {
            var nextSequential: Int = 1
            var totalBytes: Long = 0L
            val segmentSizes = LongArray(totalSegments)
            val oooFiles = HashMap<Int, File>()
            var completedCount: Int = 0
        }

        private val active = LinkedHashMap<String, AssemblyState>()

        fun appendSegment(origHash: ByteArray, segIdx: Int, segTotal: Int, segmentData: ByteArray): AppendResult {
            if (segIdx !in 1..segTotal) return AppendResult.Pending
            val origKey = RelaisCryptoPrimitives.toHexLower(origHash)
            spoolDir.mkdirs()
            val state = active.getOrPut(origKey) {
                AssemblyState(segTotal, File(spoolDir, "rx_${origKey.take(12)}_${UUID.randomUUID().toString().take(8)}.lxm"))
            }
            val slot = segIdx - 1
            val newTotal = state.totalBytes - state.segmentSizes[slot] + segmentData.size.toLong()
            if (newTotal > maxTotalBytes || spoolDir.usableSpace < segmentData.size.toLong() + minFreeHeadroomBytes) {
                onLog?.invoke("Split file resource aborted (limit/space) orig=${origKey.take(8)} total=$newTotal")
                abort(origKey)
                return AppendResult.Aborted
            }
            if (state.segmentSizes[slot] == 0L) state.completedCount++
            state.segmentSizes[slot] = segmentData.size.toLong()
            state.totalBytes = newTotal

            if (segIdx == state.nextSequential) {
                FileOutputStream(state.sequentialFile, true).use { it.write(segmentData) }
                state.nextSequential++
                flushPendingSequential(state)
            } else if (segIdx > state.nextSequential) {
                val segFile = File(spoolDir, "seg_${origKey.take(12)}_$segIdx.part")
                segFile.writeBytes(segmentData)
                state.oooFiles[segIdx] = segFile
            }
            if (state.nextSequential <= state.totalSegments) return AppendResult.Pending
            active.remove(origKey)
            return AppendResult.Completed(origHash, state.sequentialFile)
        }

        private fun flushPendingSequential(state: AssemblyState) {
            val buf = ByteArray(64 * 1024)
            while (true) {
                val partFile = state.oooFiles.remove(state.nextSequential) ?: break
                FileOutputStream(state.sequentialFile, true).use { out ->
                    partFile.inputStream().use { inp ->
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                runCatching { partFile.delete() }
                state.nextSequential++
            }
        }

        fun abort(origKey: String) {
            val st = active.remove(origKey) ?: return
            runCatching { st.sequentialFile.delete() }
            st.oooFiles.values.forEach { runCatching { it.delete() } }
            st.oooFiles.clear()
        }

        fun cleanupAll() {
            active.keys.toList().forEach(::abort)
        }
    }
}
