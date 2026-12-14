package fr.sakemaer.relais.reticulum.interfaces

import fr.sakemaer.relais.reticulum.rns.RnsConstants
import java.io.ByteArrayOutputStream

/**
 * Reticulum TCP/Serial HDLC frame encoder and streaming decoder (`0x7E` flag, `0x7D` escape XOR `0x20`).
 */
object HdlcFramer {
    const val FLAG = 0x7E
    const val ESC = 0x7D
    const val ESC_MASK = 0x20

    fun frame(payload: ByteArray): ByteArray {
        val out = ByteArray(payload.size * 2 + 2)
        var pos = 0
        out[pos++] = FLAG.toByte()
        for (b in payload) {
            val v = b.toInt() and 0xFF
            if (v == FLAG || v == ESC) {
                out[pos++] = ESC.toByte()
                out[pos++] = (v xor ESC_MASK).toByte()
            } else {
                out[pos++] = v.toByte()
            }
        }
        out[pos++] = FLAG.toByte()
        return if (pos == out.size) out else out.copyOf(pos)
    }

    class StreamDecoder(
        private val maxFrameBytes: Int = RnsConstants.MAX_PACKET_SIZE,
    ) {
        private val current = ByteArrayOutputStream(512)
        private var inFrame = false
        private var escaping = false

        fun feed(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset): List<ByteArray> {
            val frames = ArrayList<ByteArray>()
            for (i in offset until (offset + length)) {
                val v = chunk[i].toInt() and 0xFF
                if (v == FLAG) {
                    if (inFrame && current.size() > 0) {
                        frames.add(current.toByteArray())
                    }
                    current.reset()
                    inFrame = true
                    escaping = false
                } else if (inFrame) {
                    if (escaping) {
                        if (current.size() < maxFrameBytes) {
                            current.write(v xor ESC_MASK)
                        }
                        escaping = false
                    } else if (v == ESC) {
                        escaping = true
                    } else {
                        if (current.size() < maxFrameBytes) {
                            current.write(v)
                        } else {
                            // Oversized frame: reset until next FLAG
                            current.reset()
                            inFrame = false
                        }
                    }
                }
            }
            return frames
        }
    }
}
