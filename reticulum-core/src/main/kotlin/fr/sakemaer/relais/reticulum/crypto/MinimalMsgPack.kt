package fr.sakemaer.relais.reticulum.crypto

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin MessagePack encoder & decoder (no third-party dependency).
 *
 * Preserves integer, string, and byte-array map keys faithfully for LXMF/RNS wire interoperability.
 */
object MinimalMsgPack {

    private class ExactByteArrayOutputStream(initialSize: Int) : ByteArrayOutputStream(initialSize) {
        fun toExactByteArray(): ByteArray = if (count == buf.size) buf else toByteArray()
    }

    fun pack(value: Any?): ByteArray {
        val estimated = estimatePackedSize(value).coerceAtLeast(128)
        val out = ExactByteArrayOutputStream(estimated)
        writeValue(out, value)
        return out.toExactByteArray()
    }

    private fun utf8ByteLength(s: String): Int {
        var bytes = 0
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            when {
                ch.code <= 0x7F -> bytes += 1
                ch.code <= 0x7FF -> bytes += 2
                Character.isHighSurrogate(ch) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                    bytes += 4
                    i++
                }
                else -> bytes += 3
            }
            i++
        }
        return bytes
    }

    private fun estimatePackedSize(v: Any?): Int {
        val total: Long = when (v) {
            null, is Boolean -> 1L
            is Byte -> estimateIntSize(v.toLong())
            is Short -> estimateIntSize(v.toLong())
            is Int -> estimateIntSize(v.toLong())
            is Long -> estimateIntSize(v)
            is Float -> 5L
            is Double -> 9L
            is ByteArray -> {
                val len = v.size.toLong()
                val header = when {
                    len <= 0xFFL -> 2L
                    len <= 0xFFFFL -> 3L
                    else -> 5L
                }
                header + len
            }
            is String -> {
                val len = utf8ByteLength(v).toLong()
                val header = when {
                    len <= 31L -> 1L
                    len <= 0xFFL -> 2L
                    len <= 0xFFFFL -> 3L
                    else -> 5L
                }
                header + len
            }
            is List<*> -> {
                val size = v.size
                var sum = when {
                    size <= 15 -> 1L
                    size <= 0xFFFF -> 3L
                    else -> 5L
                }
                for (item in v) {
                    sum += estimatePackedSize(item).toLong()
                }
                sum
            }
            is Array<*> -> {
                val size = v.size
                var sum = when {
                    size <= 15 -> 1L
                    size <= 0xFFFF -> 3L
                    else -> 5L
                }
                for (item in v) {
                    sum += estimatePackedSize(item).toLong()
                }
                sum
            }
            is Map<*, *> -> {
                val size = v.size
                var sum = when {
                    size <= 15 -> 1L
                    size <= 0xFFFF -> 3L
                    else -> 5L
                }
                for ((k, value) in v) {
                    sum += estimatePackedSize(k).toLong()
                    sum += estimatePackedSize(value).toLong()
                }
                sum
            }
            else -> 16L
        }
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun estimateIntSize(n: Long): Long = when {
        n in 0L..127L -> 1L
        n in -32L..-1L -> 1L
        n in 0L..0xFFL -> 2L
        n in 0L..0xFFFFL -> 3L
        n in 0L..0xFFFF_FFFFL -> 5L
        n >= 0L -> 9L
        n >= Byte.MIN_VALUE -> 2L
        n >= Short.MIN_VALUE -> 3L
        n >= Int.MIN_VALUE -> 5L
        else -> 9L
    }

    fun unpack(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): Any? {
        val reader = Reader(bytes, offset, offset + length)
        return reader.readValue()
    }

    /**
     * Unpacks the first MsgPack value starting at [offset] and returns `(value, nextOffset)`.
     */
    fun unpackWithOffset(bytes: ByteArray, offset: Int = 0): Pair<Any?, Int> {
        val reader = Reader(bytes, offset, bytes.size)
        val v = reader.readValue()
        return v to reader.pos
    }

    private fun writeValue(out: ByteArrayOutputStream, v: Any?) {
        when (v) {
            null -> out.write(0xC0)
            is Boolean -> out.write(if (v) 0xC3 else 0xC2)
            is Byte -> writeInt(out, v.toLong())
            is Short -> writeInt(out, v.toLong())
            is Int -> writeInt(out, v.toLong())
            is Long -> writeInt(out, v)
            is Float -> {
                out.write(0xCA)
                val b = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putFloat(v).array()
                out.write(b)
            }
            is Double -> {
                out.write(0xCB)
                val b = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(v).array()
                out.write(b)
            }
            is ByteArray -> {
                val len = v.size
                when {
                    len <= 0xFF -> {
                        out.write(0xC4)
                        out.write(len)
                    }
                    len <= 0xFFFF -> {
                        out.write(0xC5)
                        writeU16(out, len)
                    }
                    else -> {
                        out.write(0xC6)
                        writeU32(out, len.toLong())
                    }
                }
                out.write(v)
            }
            is String -> {
                val utf8 = v.toByteArray(Charsets.UTF_8)
                val len = utf8.size
                when {
                    len <= 31 -> out.write(0xA0 or len)
                    len <= 0xFF -> {
                        out.write(0xD9)
                        out.write(len)
                    }
                    len <= 0xFFFF -> {
                        out.write(0xDA)
                        writeU16(out, len)
                    }
                    else -> {
                        out.write(0xDB)
                        writeU32(out, len.toLong())
                    }
                }
                out.write(utf8)
            }
            is List<*> -> {
                val size = v.size
                when {
                    size <= 15 -> out.write(0x90 or size)
                    size <= 0xFFFF -> {
                        out.write(0xDC)
                        writeU16(out, size)
                    }
                    else -> {
                        out.write(0xDD)
                        writeU32(out, size.toLong())
                    }
                }
                for (item in v) {
                    writeValue(out, item)
                }
            }
            is Array<*> -> writeValue(out, v.toList())
            is Map<*, *> -> {
                val size = v.size
                when {
                    size <= 15 -> out.write(0x80 or size)
                    size <= 0xFFFF -> {
                        out.write(0xDE)
                        writeU16(out, size)
                    }
                    else -> {
                        out.write(0xDF)
                        writeU32(out, size.toLong())
                    }
                }
                for ((k, value) in v) {
                    writeValue(out, k)
                    writeValue(out, value)
                }
            }
            else -> throw IllegalArgumentException("Unsupported MsgPack type: ${v::class.java.name}")
        }
    }

    private fun writeInt(out: ByteArrayOutputStream, n: Long) {
        when {
            n in 0L..127L -> out.write(n.toInt())
            n in -32L..-1L -> out.write(n.toInt() and 0xFF)
            n in 0L..0xFFL -> {
                out.write(0xCC)
                out.write(n.toInt())
            }
            n in 0L..0xFFFFL -> {
                out.write(0xCD)
                writeU16(out, n.toInt())
            }
            n in 0L..0xFFFF_FFFFL -> {
                out.write(0xCE)
                writeU32(out, n)
            }
            n >= 0L -> {
                out.write(0xCF)
                writeU64(out, n)
            }
            n >= Byte.MIN_VALUE -> {
                out.write(0xD0)
                out.write(n.toInt() and 0xFF)
            }
            n >= Short.MIN_VALUE -> {
                out.write(0xD1)
                writeU16(out, n.toInt() and 0xFFFF)
            }
            n >= Int.MIN_VALUE -> {
                out.write(0xD2)
                writeU32(out, n and 0xFFFF_FFFFL)
            }
            else -> {
                out.write(0xD3)
                writeU64(out, n)
            }
        }
    }

    private fun writeU16(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, v: Long) {
        out.write(((v ushr 24) and 0xFF).toInt())
        out.write(((v ushr 16) and 0xFF).toInt())
        out.write(((v ushr 8) and 0xFF).toInt())
        out.write((v and 0xFF).toInt())
    }

    private fun writeU64(out: ByteArrayOutputStream, v: Long) {
        for (shift in 56 downTo 0 step 8) {
            out.write(((v ushr shift) and 0xFF).toInt())
        }
    }

    private class Reader(
        private val buf: ByteArray,
        start: Int,
        private val limit: Int,
    ) {
        var pos: Int = start
            private set

        private fun readU8(): Int {
            if (pos >= limit) throw IllegalArgumentException("Unexpected EOF in MsgPack stream")
            return buf[pos++].toInt() and 0xFF
        }

        private fun readU16(): Int = (readU8() shl 8) or readU8()

        private fun readU32(): Long =
            (readU8().toLong() shl 24) or
                (readU8().toLong() shl 16) or
                (readU8().toLong() shl 8) or
                readU8().toLong()

        private fun readS64(): Long {
            var res = 0L
            for (i in 0 until 8) {
                res = (res shl 8) or readU8().toLong()
            }
            return res
        }

        private fun readBytes(len: Int): ByteArray {
            if (len < 0 || pos + len > limit) {
                throw IllegalArgumentException("Invalid MsgPack byte length: $len at $pos/$limit")
            }
            return buf.copyOfRange(pos, pos + len).also { pos += len }
        }

        fun readValue(): Any? {
            val tag = readU8()
            return when {
                tag <= 0x7F -> tag.toLong()
                tag in 0x80..0x8F -> readMap(tag and 0x0F)
                tag in 0x90..0x9F -> readArray(tag and 0x0F)
                tag in 0xA0..0xBF -> String(readBytes(tag and 0x1F), Charsets.UTF_8)
                tag >= 0xE0 -> tag.toByte().toLong()
                else -> when (tag) {
                    0xC0 -> null
                    0xC2 -> false
                    0xC3 -> true
                    0xC4 -> readBytes(readU8())
                    0xC5 -> readBytes(readU16())
                    0xC6 -> readBytes(readU32().toInt())
                    0xCA -> {
                        val b = readBytes(4)
                        ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN).float.toDouble()
                    }
                    0xCB -> {
                        val b = readBytes(8)
                        ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN).double
                    }
                    0xCC -> readU8().toLong()
                    0xCD -> readU16().toLong()
                    0xCE -> readU32()
                    0xCF -> readS64()
                    0xD0 -> readU8().toByte().toLong()
                    0xD1 -> readU16().toShort().toLong()
                    0xD2 -> readU32().toInt().toLong()
                    0xD3 -> readS64()
                    0xD9 -> String(readBytes(readU8()), Charsets.UTF_8)
                    0xDA -> String(readBytes(readU16()), Charsets.UTF_8)
                    0xDB -> String(readBytes(readU32().toInt()), Charsets.UTF_8)
                    0xDC -> readArray(readU16())
                    0xDD -> readArray(readU32().toInt())
                    0xDE -> readMap(readU16())
                    0xDF -> readMap(readU32().toInt())
                    else -> throw IllegalArgumentException("Unsupported MsgPack tag: 0x${tag.toString(16)}")
                }
            }
        }

        private fun readArray(count: Int): List<Any?> {
            require(count in 0..100_000) { "MsgPack array too large: $count" }
            val list = ArrayList<Any?>(count)
            for (i in 0 until count) {
                list.add(readValue())
            }
            return list
        }

        private fun readMap(count: Int): Map<Any?, Any?> {
            require(count in 0..100_000) { "MsgPack map too large: $count" }
            val map = LinkedHashMap<Any?, Any?>(count)
            for (i in 0 until count) {
                val k = readValue()
                val v = readValue()
                map[k] = v
            }
            return map
        }
    }
}
