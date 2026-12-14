package fr.sakemaer.relais.reticulum.rns

/**
 * Inbound packet filter and deduplication exemptions matching `RNS/Transport.py` 1.6.2.
 */
internal object RnsTransportPacketFilter {

    enum class InboundDecision {
        DROP,
        PROCESS_NEW,
        PROCESS_ANNOUNCE_UPDATE_ONLY,
    }

    fun evaluateInbound(
        unpacked: RnsPacket,
        localTransportIdHash: ByteArray,
        pathTable: PathTable,
        interfaceId: String,
        isDirectLocal: Boolean,
    ): InboundDecision {
        if (isForeignTransportPacket(unpacked, localTransportIdHash)) return InboundDecision.DROP
        val pktHash = unpacked.packetHash()
        val isSingleAnnounce = unpacked.packetType == RnsConstants.PKT_ANNOUNCE &&
            unpacked.destinationType == RnsConstants.DEST_SINGLE
        if (!isSingleAnnounce) {
            val accept = isPacketHashDeduplicationExempt(unpacked) || pathTable.markPacketSeenIfNew(pktHash)
            return if (accept) InboundDecision.PROCESS_NEW else InboundDecision.DROP
        }
        if (pathTable.markPacketSeenIfNew(pktHash)) {
            return InboundDecision.PROCESS_NEW
        }
        val canUpdate = pathTable.canAcceptAnnounce(
            destHash = unpacked.destinationHash,
            hops = (unpacked.hops + 1).coerceAtLeast(1),
            interfaceId = interfaceId,
            isDirectLocal = isDirectLocal,
            randomBlob = extractAnnounceRandomBlob(unpacked),
            isPathResponse = unpacked.context == RnsConstants.CONTEXT_PATH_RESPONSE,
        )
        return if (canUpdate) InboundDecision.PROCESS_ANNOUNCE_UPDATE_ONLY else InboundDecision.DROP
    }

    fun isForeignTransportPacket(packet: RnsPacket, localTransportIdHash: ByteArray): Boolean {
        if (packet.headerType != RnsConstants.HEADER_2) return false
        if (packet.packetType == RnsConstants.PKT_ANNOUNCE) return false
        val tid = packet.transportId ?: return false
        return !tid.contentEquals(localTransportIdHash)
    }

    /**
     * Contexts exempted from `packet_hashlist` duplicate blocking (`RNS/Transport.py:1927-1932`).
     */
    fun isPacketHashDeduplicationExempt(packet: RnsPacket): Boolean = when (packet.context) {
        RnsConstants.CONTEXT_KEEPALIVE,
        RnsConstants.CONTEXT_RESOURCE,
        RnsConstants.CONTEXT_RESOURCE_REQ,
        RnsConstants.CONTEXT_RESOURCE_PRF,
        RnsConstants.CONTEXT_CACHE_REQUEST,
        RnsConstants.CONTEXT_CHANNEL,
        RnsConstants.CONTEXT_LRPROOF,
        -> true
        else -> packet.packetType == RnsConstants.PKT_ANNOUNCE &&
            packet.destinationType == RnsConstants.DEST_SINGLE
    }

    fun extractAnnounceRandomBlob(packet: RnsPacket): ByteArray? {
        if (packet.packetType != RnsConstants.PKT_ANNOUNCE) return null
        if (packet.data.size < 84) return null
        return packet.data.copyOfRange(74, 84)
    }
}
