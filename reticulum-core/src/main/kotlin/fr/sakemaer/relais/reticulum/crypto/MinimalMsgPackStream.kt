package fr.sakemaer.relais.reticulum.crypto

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Disk-backed binary payload representation compatible with [MinimalMsgPackStream].
 */
data class StreamedBinary(
    val file: File,
    val length: Long = file.length(),
    val headerBytes: ByteArray = ByteArray(0),
)

data class UnpackedLxmfStream(
    val items: List<Any?>,
    val arrayHeaderBytes: Int,
    val fourElementEndOffset: Long,
)

/**
 * Pure-Kotlin streaming MessagePack encoder & decoder supporting multi-hundred-MiB binaries on disk.
 */
object MinimalMsgPackStream {

    private const val IO_BUFFER_BYTES = 64 * 1024
    private const val DEFAULT_LARGE_THRESHOLD = 256 * 1024
    private const val MIN_FREE_DISK_HEADROOM = 64L * 1024L * 1024L

    class CountingInputStream(input: InputStream) : FilterInputStream(BufferedInputStream(input, IO_BUFFER_BYTES)) {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }

        override fun skip(n: Long): Long {
            val skipped = super.skip(n)
            if (skipped > 0) bytesRead += skipped
            return skipped
        }
    }

    fun packToStream(out: OutputStream, value: Any?) {
        when (value) {
            null -> out.write(0xC0)
            is Boolean -> out.write(if (value) 0xC3 else 0xC2)
            is Byte -> writeInt(out, value.toLong())
            is Short -> writeInt(out, value.toLong())
            is Int -> writeInt(out, value.toLong())
            is Long -> writeInt(out, value)
            is Float -> {
                out.write(0xCA)
                out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putFloat(value).array())
            }
            is Double -> {
                out.write(0xCB)
                out.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(value).array())
            }
            is ByteArray -> writeByteArray(out, value)
            is StreamedBinary -> writeStreamedBinary(out, value)
            is String -> writeString(out, value)
            is List<*> -> writeList(out, value)
            is Array<*> -> writeList(out, value.toList())
            is Map<*, *> -> writeMap(out, value)
            else -> throw IllegalArgumentException("Unsupported MsgPack type: ${value::class.java.name}")
        }
    }

    fun unpackFromStream(
        input: InputStream,
        spoolDir: File? = null,
        largeBinaryThreshold: Int = DEFAULT_LARGE_THRESHOLD,
        skipBinaryUnderMapKeys: Set<Int> = emptySet(),
        createdSpoolFiles: MutableList<File>? = null,
    ): Any? {
        val counting = input as? CountingInputStream ?: CountingInputStream(input)
        return StreamReader(
            input = counting,
            spoolDir = spoolDir,
            largeBinaryThreshold = largeBinaryThreshold,
            skipBinaryUnderMapKeys = skipBinaryUnderMapKeys,
            createdSpoolFiles = createdSpoolFiles,
        ).readValue(skipBinaries = false)
    }

    fun unpackTopLevelLxmfArray(
        input: CountingInputStream,
        spoolDir: File?,
        largeBinaryThreshold: Int = DEFAULT_LARGE_THRESHOLD,
        skipBinaryUnderMapKeys: Set<Int> = emptySet(),
        createdSpoolFiles: MutableList<File>? = null,
    ): UnpackedLxmfStream? {
        val reader = StreamReader(
            input = input,
            spoolDir = spoolDir,
            largeBinaryThreshold = largeBinaryThreshold,
            skipBinaryUnderMapKeys = skipBinaryUnderMapKeys,
            createdSpoolFiles = createdSpoolFiles,
        )
        val start = input.bytesRead
        val tag = reader.readU8()
        val count = when {
            tag in 0x90..0x9F -> tag and 0x0F
            tag == 0xDC -> reader.readU16()
            tag == 0xDD -> reader.readU32().toInt()
            else -> return null
        }
        if (count !in 4..100_000) return null
        val headerBytes = (input.bytesRead - start).toInt()
        val items = ArrayList<Any?>(count)
        var fourEnd = start
        for (i in 0 until count) {
            items.add(reader.readValue(skipBinaries = false))
            if (i == 3) fourEnd = input.bytesRead
        }
        return UnpackedLxmfStream(items, headerBytes, fourEnd)
    }

    private fun writeByteArray(out: OutputStream, bytes: ByteArray) {
        writeBinHeader(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeStreamedBinary(out: OutputStream, bin: StreamedBinary) {
        val len = bin.length
        require(len in 0L..0xFFFF_FFFFL) { "MsgPack binary length out of range: $len" }
        writeBinHeader(out, len)
        val buf = ByteArray(IO_BUFFER_BYTES)
        FileInputStream(bin.file).use { inp ->
            var remaining = len
            while (remaining > 0L) {
                val want = minOf(remaining, buf.size.toLong()).toInt()
                val n = inp.read(buf, 0, want)
                if (n <= 0) throw IOException("Unexpected EOF streaming ${bin.file.name} ($remaining remaining)")
                out.write(buf, 0, n)
                remaining -= n
            }
        }
    }

    private fun writeBinHeader(out: OutputStream, len: Long) {
        when {
            len <= 0xFFL -> { out.write(0xC4); out.write(len.toInt()) }
            len <= 0xFFFFL -> { out.write(0xC5); writeU16(out, len.toInt()) }
            else -> { out.write(0xC6); writeU32(out, len) }
        }
    }

    private fun writeString(out: OutputStream, s: String) {
        val utf8 = s.toByteArray(Charsets.UTF_8)
        val len = utf8.size
        when {
            len <= 31 -> out.write(0xA0 or len)
            len <= 0xFF -> { out.write(0xD9); out.write(len) }
            len <= 0xFFFF -> { out.write(0xDA); writeU16(out, len) }
            else -> { out.write(0xDB); writeU32(out, len.toLong()) }
        }
        out.write(utf8)
    }

    private fun writeList(out: OutputStream, list: List<*>) {
        val size = list.size
        when {
            size <= 15 -> out.write(0x90 or size)
            size <= 0xFFFF -> { out.write(0xDC); writeU16(out, size) }
            else -> { out.write(0xDD); writeU32(out, size.toLong()) }
        }
        for (item in list) packToStream(out, item)
    }

    private fun writeMap(out: OutputStream, map: Map<*, *>) {
        val size = map.size
        when {
            size <= 15 -> out.write(0x80 or size)
            size <= 0xFFFF -> { out.write(0xDE); writeU16(out, size) }
            else -> { out.write(0xDF); writeU32(out, size.toLong()) }
        }
        for ((k, v) in map) {
            packToStream(out, k)
            packToStream(out, v)
        }
    }

    private fun writeInt(out: OutputStream, n: Long) {
        when {
            n in 0L..127L -> out.write(n.toInt())
            n in -32L..-1L -> out.write(n.toInt() and 0xFF)
            n in 0L..0xFFL -> { out.write(0xCC); out.write(n.toInt()) }
            n in 0L..0xFFFFL -> { out.write(0xCD); writeU16(out, n.toInt()) }
            n in 0L..0xFFFF_FFFFL -> { out.write(0xCE); writeU32(out, n) }
            n >= 0L -> { out.write(0xCF); writeU64(out, n) }
            n >= Byte.MIN_VALUE -> { out.write(0xD0); out.write(n.toInt() and 0xFF) }
            n >= Short.MIN_VALUE -> { out.write(0xD1); writeU16(out, n.toInt() and 0xFFFF) }
            n >= Int.MIN_VALUE -> { out.write(0xD2); writeU32(out, n and 0xFFFF_FFFFL) }
            else -> { out.write(0xD3); writeU64(out, n) }
        }
    }

    private fun writeU16(out: OutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeU32(out: OutputStream, v: Long) {
        out.write(((v ushr 24) and 0xFF).toInt())
        out.write(((v ushr 16) and 0xFF).toInt())
        out.write(((v ushr 8) and 0xFF).toInt())
        out.write((v and 0xFF).toInt())
    }

    private fun writeU64(out: OutputStream, v: Long) {
        for (shift in 56 downTo 0 step 8) out.write(((v ushr shift) and 0xFF).toInt())
    }

    private class StreamReader(
        private val input: CountingInputStream,
        private val spoolDir: File?,
        private val largeBinaryThreshold: Int,
        private val skipBinaryUnderMapKeys: Set<Int>,
        private val createdSpoolFiles: MutableList<File>?,
    ) {
        fun readU8(): Int {
            val b = input.read()
            if (b < 0) throw IOException("Unexpected EOF in MsgPack stream")
            return b
        }

        fun readU16(): Int = (readU8() shl 8) or readU8()

        fun readU32(): Long =
            (readU8().toLong() shl 24) or
                (readU8().toLong() shl 16) or
                (readU8().toLong() shl 8) or
                readU8().toLong()

        private fun readS64(): Long {
            var res = 0L
            for (i in 0 until 8) res = (res shl 8) or readU8().toLong()
            return res
        }

        private fun readExactBytes(len: Int): ByteArray {
            require(len in 0..64 * 1024 * 1024) { "Invalid inline MsgPack length: $len" }
            val out = ByteArray(len)
            var pos = 0
            while (pos < len) {
                val n = input.read(out, pos, len - pos)
                if (n <= 0) throw IOException("Unexpected EOF reading $len bytes")
                pos += n
            }
            return out
        }

        private fun skipExact(len: Long) {
            val buf = ByteArray(8192)
            var remaining = len
            while (remaining > 0L) {
                val want = minOf(remaining, buf.size.toLong()).toInt()
                val n = input.read(buf, 0, want)
                if (n <= 0) throw IOException("Unexpected EOF skipping $len bytes")
                remaining -= n
            }
        }

        private fun readBinary(len: Long, skip: Boolean): Any? {
            require(len in 0L..1_200_000_000L) { "MsgPack binary exceeds streaming cap: $len" }
            if (skip) {
                skipExact(len)
                return null
            }
            val dir = spoolDir
            if (len < largeBinaryThreshold.toLong() || dir == null) {
                return readExactBytes(len.toInt())
            }
            dir.mkdirs()
            if (dir.usableSpace < len + MIN_FREE_DISK_HEADROOM) {
                throw IOException("Insufficient disk space to spool $len bytes")
            }
            val tmpFile = File(dir, "att_${UUID.randomUUID()}.bin")
            createdSpoolFiles?.add(tmpFile)
            val header = ByteArray(minOf(len, 32L).toInt())
            var headerCaptured = 0
            val buf = ByteArray(IO_BUFFER_BYTES)
            FileOutputStream(tmpFile).use { out ->
                var remaining = len
                while (remaining > 0L) {
                    val want = minOf(remaining, buf.size.toLong()).toInt()
                    val n = input.read(buf, 0, want)
                    if (n <= 0) throw IOException("Unexpected EOF spooling $len bytes")
                    if (headerCaptured < header.size) {
                        val copyLen = minOf(n, header.size - headerCaptured)
                        System.arraycopy(buf, 0, header, headerCaptured, copyLen)
                        headerCaptured += copyLen
                    }
                    out.write(buf, 0, n)
                    remaining -= n
                }
            }
            return StreamedBinary(tmpFile, len, header)
        }

        fun readValue(skipBinaries: Boolean): Any? {
            val tag = readU8()
            return when {
                tag <= 0x7F -> tag.toLong()
                tag in 0x80..0x8F -> readMap(tag and 0x0F, skipBinaries)
                tag in 0x90..0x9F -> readArray(tag and 0x0F, skipBinaries)
                tag in 0xA0..0xBF -> String(readExactBytes(tag and 0x1F), Charsets.UTF_8)
                tag >= 0xE0 -> tag.toByte().toLong()
                else -> when (tag) {
                    0xC0 -> null
                    0xC2 -> false
                    0xC3 -> true
                    0xC4 -> readBinary(readU8().toLong(), skipBinaries)
                    0xC5 -> readBinary(readU16().toLong(), skipBinaries)
                    0xC6 -> readBinary(readU32(), skipBinaries)
                    0xCA -> ByteBuffer.wrap(readExactBytes(4)).order(ByteOrder.BIG_ENDIAN).float.toDouble()
                    0xCB -> ByteBuffer.wrap(readExactBytes(8)).order(ByteOrder.BIG_ENDIAN).double
                    0xCC -> readU8().toLong()
                    0xCD -> readU16().toLong()
                    0xCE -> readU32()
                    0xCF -> readS64()
                    0xD0 -> readU8().toByte().toLong()
                    0xD1 -> readU16().toShort().toLong()
                    0xD2 -> readU32().toInt().toLong()
                    0xD3 -> readS64()
                    0xD9 -> String(readExactBytes(readU8()), Charsets.UTF_8)
                    0xDA -> String(readExactBytes(readU16()), Charsets.UTF_8)
                    0xDB -> String(readExactBytes(readU32().toInt()), Charsets.UTF_8)
                    0xDC -> readArray(readU16(), skipBinaries)
                    0xDD -> readArray(readU32().toInt(), skipBinaries)
                    0xDE -> readMap(readU16(), skipBinaries)
                    0xDF -> readMap(readU32().toInt(), skipBinaries)
                    else -> throw IllegalArgumentException("Unsupported MsgPack tag: 0x${tag.toString(16)}")
                }
            }
        }

        private fun readArray(count: Int, skipBinaries: Boolean): List<Any?> {
            require(count in 0..100_000) { "MsgPack array too large: $count" }
            val list = ArrayList<Any?>(count)
            for (i in 0 until count) list.add(readValue(skipBinaries))
            return list
        }

        private fun readMap(count: Int, parentSkip: Boolean): Map<Any?, Any?> {
            require(count in 0..100_000) { "MsgPack map too large: $count" }
            val map = LinkedHashMap<Any?, Any?>(count)
            for (i in 0 until count) {
                val k = readValue(parentSkip)
                val keyInt = (k as? Number)?.toInt()
                val childSkip = parentSkip || (keyInt != null && keyInt in skipBinaryUnderMapKeys)
                val v = readValue(childSkip)
                if (!childSkip) map[k] = v else map[k] = null
            }
            return map
        }
    }
}
