package fr.sakemaer.relais.reticulum.rns

/**
 * Pure-Kotlin SHA-256 midstate engine for zero-allocation PoW stamping.
 */
internal class Sha256MidstateEngine(
    material: ByteArray,
    private val suffixLen: Int,
) {
    private val midState = INITIAL_H.copyOf()
    private val tailLen: Int
    private val workTemplate: ByteArray
    private val blockCount: Int

    init {
        val fullBytes = (material.size / 64) * 64
        if (fullBytes > 0) {
            val wScratch = IntArray(64)
            var off = 0
            while (off < fullBytes) {
                compressBlock(midState, material, off, wScratch)
                off += 64
            }
        }
        tailLen = material.size - fullBytes
        val totalRem = tailLen + suffixLen
        blockCount = (totalRem + 9 + 63) / 64
        workTemplate = ByteArray(blockCount * 64)
        if (tailLen > 0) {
            System.arraycopy(material, fullBytes, workTemplate, 0, tailLen)
        }
        workTemplate[totalRem] = 0x80.toByte()
        val totalBits = (material.size + suffixLen).toLong() * 8L
        val lenOff = workTemplate.size - 8
        for (i in 0 until 8) {
            workTemplate[lenOff + i] = ((totalBits ushr ((7 - i) * 8)) and 0xFFL).toByte()
        }
    }

    fun newRunner(initialSuffix: ByteArray): Runner {
        require(initialSuffix.size == suffixLen)
        val buf = workTemplate.copyOf()
        System.arraycopy(initialSuffix, 0, buf, tailLen, suffixLen)
        return Runner(midState, buf, tailLen, suffixLen, blockCount)
    }

    class Runner(
        private val midState: IntArray,
        private val workBuf: ByteArray,
        private val suffixOff: Int,
        private val suffixLen: Int,
        private val blockCount: Int,
    ) {
        private val state = IntArray(8)
        private val wScratch = IntArray(64)

        fun setSuffix(suffix: ByteArray) {
            System.arraycopy(suffix, 0, workBuf, suffixOff, suffixLen)
        }

        fun extractSuffix(): ByteArray = workBuf.copyOfRange(suffixOff, suffixOff + suffixLen)

        fun incrementCounter(stepHint: Int) {
            var idx = suffixOff + suffixLen - 1
            val minIdx = suffixOff
            while (idx >= minIdx) {
                val next = (workBuf[idx].toInt() and 0xFF) + 1
                workBuf[idx] = next.toByte()
                if (next <= 0xFF) break
                idx--
            }
            if ((stepHint and 0xFFFF) == 0 && suffixLen > 8) {
                val carryIdx = suffixOff + ((stepHint ushr 16) % (suffixLen - 8).coerceAtLeast(1))
                workBuf[carryIdx] = (workBuf[carryIdx].toInt() + 1).toByte()
            }
        }

        fun digestTopMatches(targetW0: Int, targetW1: Int): Boolean {
            runCompression()
            val cmp0 = Integer.compareUnsigned(state[0], targetW0)
            if (cmp0 < 0) return true
            if (cmp0 > 0) return false
            return Integer.compareUnsigned(state[1], targetW1) <= 0
        }

        fun digest(): ByteArray {
            runCompression()
            val out = ByteArray(32)
            for (i in 0 until 8) {
                val v = state[i]
                out[i * 4] = (v ushr 24).toByte()
                out[i * 4 + 1] = (v ushr 16).toByte()
                out[i * 4 + 2] = (v ushr 8).toByte()
                out[i * 4 + 3] = v.toByte()
            }
            return out
        }

        private fun runCompression() {
            System.arraycopy(midState, 0, state, 0, 8)
            var off = 0
            var b = 0
            while (b < blockCount) {
                compressBlock(state, workBuf, off, wScratch)
                off += 64
                b++
            }
        }
    }

    companion object {
        private val INITIAL_H = intArrayOf(
            0x6a09e667,
            0xbb67ae85.toInt(),
            0x3c6ef372,
            0xa54ff53a.toInt(),
            0x510e527f,
            0x9b05688c.toInt(),
            0x1f83d9ab,
            0x5be0cd19,
        )

        private val K = intArrayOf(
            0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(),
            0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
            0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3,
            0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
            0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc,
            0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
            0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(),
            0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
            0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
            0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
            0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(),
            0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
            0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
            0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
            0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(),
            0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
        )

        private fun compressBlock(state: IntArray, buf: ByteArray, offset: Int, w: IntArray) {
            var j = 0
            var p = offset
            while (j < 16) {
                w[j] = ((buf[p].toInt() and 0xFF) shl 24) or
                    ((buf[p + 1].toInt() and 0xFF) shl 16) or
                    ((buf[p + 2].toInt() and 0xFF) shl 8) or
                    (buf[p + 3].toInt() and 0xFF)
                j++
                p += 4
            }
            while (j < 64) {
                val w15 = w[j - 15]
                val w2 = w[j - 2]
                val s0 = Integer.rotateRight(w15, 7) xor Integer.rotateRight(w15, 18) xor (w15 ushr 3)
                val s1 = Integer.rotateRight(w2, 17) xor Integer.rotateRight(w2, 19) xor (w2 ushr 10)
                w[j] = w[j - 16] + s0 + w[j - 7] + s1
                j++
            }
            var a = state[0]
            var b = state[1]
            var c = state[2]
            var d = state[3]
            var e = state[4]
            var f = state[5]
            var g = state[6]
            var h = state[7]

            var i = 0
            while (i < 64) {
                val s1 = Integer.rotateRight(e, 6) xor Integer.rotateRight(e, 11) xor Integer.rotateRight(e, 25)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = h + s1 + ch + K[i] + w[i]
                val s0 = Integer.rotateRight(a, 2) xor Integer.rotateRight(a, 13) xor Integer.rotateRight(a, 22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj

                h = g
                g = f
                f = e
                e = d + temp1
                d = c
                c = b
                b = a
                a = temp1 + temp2
                i++
            }
            state[0] += a
            state[1] += b
            state[2] += c
            state[3] += d
            state[4] += e
            state[5] += f
            state[6] += g
            state[7] += h
        }
    }
}
