package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives

/**
 * Reticulum wire packet encoder/decoder (`HEADER_1` and `HEADER_2`).
 */
data class RnsPacket(
    val headerType: Int = RnsConstants.HEADER_1,
    val contextFlag: Int = RnsConstants.FLAG_UNSET,
    val propagationType: Int = RnsConstants.PROPAGATION_BROADCAST,
    val destinationType: Int = RnsConstants.DEST_SINGLE,
    val packetType: Int = RnsConstants.PKT_DATA,
    val hops: Int = 0,
    val transportId: ByteArray? = null,
    val destinationHash: ByteArray,
    val context: Int = RnsConstants.CONTEXT_NONE,
    val data: ByteArray,
    val ifacFlag: Int = 0,
) {
    init {
        require(destinationHash.size == RnsConstants.TRUNCATED_HASH_BYTES) {
            "Destination hash must be 16 bytes"
        }
        if (headerType == RnsConstants.HEADER_2) {
            require(transportId != null && transportId.size == RnsConstants.TRUNCATED_HASH_BYTES) {
                "HEADER_2 requires 16-byte transportId"
            }
        }
    }

    val flagsByte: Int
        get() = ((ifacFlag and 0x01) shl 7) or
            ((headerType and 0x01) shl 6) or
            ((contextFlag and 0x01) shl 5) or
            ((propagationType and 0x01) shl 4) or
            ((destinationType and 0x03) shl 2) or
            (packetType and 0x03)

    fun pack(): ByteArray {
        val headerSize = if (headerType == RnsConstants.HEADER_2) RnsConstants.HEADER_MAXSIZE else RnsConstants.HEADER_MINSIZE
        val out = ByteArray(headerSize + data.size)
        var p = 0
        out[p++] = flagsByte.toByte()
        out[p++] = (hops and 0xFF).toByte()
        if (headerType == RnsConstants.HEADER_2) {
            System.arraycopy(transportId!!, 0, out, p, 16)
            p += 16
        }
        System.arraycopy(destinationHash, 0, out, p, 16)
        p += 16
        out[p++] = (context and 0xFF).toByte()
        System.arraycopy(data, 0, out, p, data.size)
        return out
    }

    /**
     * Returns the canonical hashable byte slice per RNS spec:
     * `((flags & 0x0F)) || destinationHash[16] || context[1] || data[...]`.
     */
    fun getHashablePart(): ByteArray {
        val out = ByteArray(1 + 16 + 1 + data.size)
        out[0] = (flagsByte and 0x0F).toByte()
        System.arraycopy(destinationHash, 0, out, 1, 16)
        out[17] = (context and 0xFF).toByte()
        System.arraycopy(data, 0, out, 18, data.size)
        return out
    }

    fun packetHash(): ByteArray = RelaisCryptoPrimitives.sha256(getHashablePart())

    fun truncatedHash(): ByteArray = packetHash().copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES)

    fun withIncrementedHop(): RnsPacket = copy(hops = (hops + 1).coerceAtMost(255))

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RnsPacket) return false
        return flagsByte == other.flagsByte &&
            hops == other.hops &&
            (transportId?.contentEquals(other.transportId ?: ByteArray(0)) ?: (other.transportId == null)) &&
            destinationHash.contentEquals(other.destinationHash) &&
            context == other.context &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var r = flagsByte
        r = 31 * r + hops
        r = 31 * r + destinationHash.contentHashCode()
        r = 31 * r + context
        r = 31 * r + data.contentHashCode()
        return r
    }

    companion object {
        fun unpack(raw: ByteArray): RnsPacket? {
            if (raw.size < RnsConstants.HEADER_MINSIZE || raw.size > RnsConstants.MAX_PACKET_SIZE) {
                return null
            }
            val flags = raw[0].toInt() and 0xFF
            val ifacFlag = (flags ushr 7) and 0x01
            if (ifacFlag != 0) {
                // IFAC interfaces strip IFAC before handing to transport
                return null
            }
            val headerType = (flags ushr 6) and 0x01
            val contextFlag = (flags ushr 5) and 0x01
            val propagationType = (flags ushr 4) and 0x01
            val destType = (flags ushr 2) and 0x03
            val packetType = flags and 0x03
            val hops = raw[1].toInt() and 0xFF

            val minSize = if (headerType == RnsConstants.HEADER_2) RnsConstants.HEADER_MAXSIZE else RnsConstants.HEADER_MINSIZE
            if (raw.size < minSize) return null

            var p = 2
            val transportId = if (headerType == RnsConstants.HEADER_2) {
                raw.copyOfRange(p, p + 16).also { p += 16 }
            } else {
                null
            }
            val destHash = raw.copyOfRange(p, p + 16).also { p += 16 }
            val context = raw[p++].toInt() and 0xFF
            val data = raw.copyOfRange(p, raw.size)

            return RnsPacket(
                headerType = headerType,
                contextFlag = contextFlag,
                propagationType = propagationType,
                destinationType = destType,
                packetType = packetType,
                hops = hops,
                transportId = transportId,
                destinationHash = destHash,
                context = context,
                data = data,
                ifacFlag = ifacFlag,
            )
        }
    }
}
