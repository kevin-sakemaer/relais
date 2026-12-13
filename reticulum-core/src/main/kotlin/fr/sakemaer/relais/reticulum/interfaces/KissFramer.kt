package fr.sakemaer.relais.reticulum.interfaces

import java.io.ByteArrayOutputStream

/**
 * KISS framing encoder and streaming decoder (`FEND=0xC0`, `FESC=0xDB`, `TFEND=0xDC`, `TFESC=0xDD`).
 */
object KissFramer {
    const val FEND = 0xC0
    const val FESC = 0xDB
    const val TFEND = 0xDC
    const val TFESC = 0xDD

    data class KissFrame(
        val command: Int,
        val payload: ByteArray,
    )

    fun encode(command: Int, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(payload.size + 8)
        out.write(FEND)
        out.write(command and 0xFF)
        for (b in payload) {
            when (val v = b.toInt() and 0xFF) {
                FEND -> {
                    out.write(FESC)
                    out.write(TFEND)
                }
                FESC -> {
                    out.write(FESC)
                    out.write(TFESC)
                }
                else -> out.write(v)
            }
        }
        out.write(FEND)
        return out.toByteArray()
    }

    class StreamDecoder(
        private val maxFrameBytes: Int = 2048,
    ) {
        private val buf = ByteArrayOutputStream(512)
        private var inFrame = false
        private var escaping = false
        private var command = -1

        fun feed(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset): List<KissFrame> {
            val out = ArrayList<KissFrame>()
            for (i in offset until (offset + length)) {
                val v = chunk[i].toInt() and 0xFF
                if (v == FEND) {
                    if (inFrame && command >= 0) {
                        out.add(KissFrame(command = command, payload = buf.toByteArray()))
                    }
                    buf.reset()
                    inFrame = true
                    escaping = false
                    command = -1
                } else if (inFrame) {
                    if (command < 0) {
                        command = v
                    } else if (escaping) {
                        when (v) {
                            TFEND -> writeBounded(FEND)
                            TFESC -> writeBounded(FESC)
                        }
                        escaping = false
                    } else if (v == FESC) {
                        escaping = true
                    } else {
                        writeBounded(v)
                    }
                }
            }
            return out
        }

        private fun writeBounded(byteVal: Int) {
            if (buf.size() < maxFrameBytes) {
                buf.write(byteVal)
            }
        }
    }
}
