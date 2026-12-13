package fr.sakemaer.relais.reticulum.interfaces

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * BLE-Reticulum (`ble-reticulum` / Columba) compatible GATT UUIDs & packet fragmentation codec.
 *
 * Fragment wire header (5 bytes):
 * `[flags(1): START=0x01 / CONTINUE=0x02 / END=0x03] || [seq(2 BE)] || [index(2 BE)] || payload`
 */
object BleFragmentationCodec {

    val SERVICE_UUID: UUID = UUID.fromString("37145b00-442d-4a94-917f-8f42c5da28e3")
    val RX_CHAR_UUID: UUID = UUID.fromString("37145b01-442d-4a94-917f-8f42c5da28e3")
    val TX_CHAR_UUID: UUID = UUID.fromString("37145b02-442d-4a94-917f-8f42c5da28e3")
    val IDENTITY_CHAR_UUID: UUID = UUID.fromString("37145b03-442d-4a94-917f-8f42c5da28e3")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val TYPE_CONTINUE = 0x00
    const val TYPE_START = 0x01
    const val TYPE_END = 0x02
    const val HEADER_BYTES = 5

    fun fragment(packet: ByteArray, mtu: Int, sequence: Int): List<ByteArray> {
        val maxPayload = (mtu - 3 - HEADER_BYTES).coerceAtLeast(15)
        if (packet.size <= maxPayload) {
            val single = ByteArray(HEADER_BYTES + packet.size)
            val hdr = ByteBuffer.wrap(single).order(ByteOrder.BIG_ENDIAN)
            hdr.put((TYPE_START or TYPE_END).toByte())
            hdr.putShort((sequence and 0xFFFF).toShort())
            hdr.putShort(0.toShort())
            System.arraycopy(packet, 0, single, HEADER_BYTES, packet.size)
            return listOf(single)
        }
        val chunks = ArrayList<ByteArray>()
        var offset = 0
        var idx = 0
        while (offset < packet.size) {
            val len = minOf(maxPayload, packet.size - offset)
            val isFirst = offset == 0
            val isLast = offset + len >= packet.size
            val type = when {
                isFirst && isLast -> TYPE_START or TYPE_END
                isFirst -> TYPE_START
                isLast -> TYPE_END
                else -> TYPE_CONTINUE
            }
            val frag = ByteArray(HEADER_BYTES + len)
            val hdr = ByteBuffer.wrap(frag).order(ByteOrder.BIG_ENDIAN)
            hdr.put(type.toByte())
            hdr.putShort((sequence and 0xFFFF).toShort())
            hdr.putShort((idx and 0xFFFF).toShort())
            System.arraycopy(packet, offset, frag, HEADER_BYTES, len)
            chunks.add(frag)
            offset += len
            idx++
        }
        return chunks
    }

    class Reassembler(
        private val timeoutMs: Long = 10_000L,
        private val maxPacketBytes: Int = 1024,
    ) {
        private data class Pending(
            val createdAtMs: Long,
            val chunks: MutableMap<Int, ByteArray> = LinkedHashMap(),
            var lastIndex: Int? = null,
            var totalBytes: Int = 0,
        )

        private val pendingByPeerSeq = ConcurrentHashMap<String, Pending>()

        fun feed(peerKey: String, fragment: ByteArray, nowMs: Long = System.currentTimeMillis()): ByteArray? {
            pruneExpired(nowMs)
            if (fragment.size < HEADER_BYTES) return null
            val hdr = ByteBuffer.wrap(fragment).order(ByteOrder.BIG_ENDIAN)
            val type = hdr.get().toInt() and 0xFF
            val seq = hdr.short.toInt() and 0xFFFF
            val idx = hdr.short.toInt() and 0xFFFF
            val body = fragment.copyOfRange(HEADER_BYTES, fragment.size)

            // Single-fragment packet fast path
            if ((type and TYPE_START) != 0 && (type and TYPE_END) != 0 && idx == 0) {
                return body
            }

            val mapKey = "$peerKey#$seq"
            val entry = if ((type and TYPE_START) != 0) {
                Pending(createdAtMs = nowMs).also { pendingByPeerSeq[mapKey] = it }
            } else {
                pendingByPeerSeq[mapKey] ?: return null
            }

            if (entry.totalBytes + body.size > maxPacketBytes) {
                pendingByPeerSeq.remove(mapKey)
                return null
            }
            if (!entry.chunks.containsKey(idx)) {
                entry.chunks[idx] = body
                entry.totalBytes += body.size
            }
            if ((type and TYPE_END) != 0) {
                entry.lastIndex = idx
            }

            val endIdx = entry.lastIndex ?: return null
            if (entry.chunks.size == endIdx + 1) {
                val out = ByteArrayOutputStream(entry.totalBytes)
                for (i in 0..endIdx) {
                    val part = entry.chunks[i] ?: return null
                    out.write(part)
                }
                pendingByPeerSeq.remove(mapKey)
                return out.toByteArray()
            }
            return null
        }

        private fun pruneExpired(nowMs: Long) {
            val cutoff = nowMs - timeoutMs
            pendingByPeerSeq.entries.removeIf { it.value.createdAtMs < cutoff }
        }
    }
}
