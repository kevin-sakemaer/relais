package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsTransport

/**
 * Unacknowledged fire-and-forget opportunistic single-packet sender for ephemeral signals
 * (typing indicators) and single-packet proof verification.
 */
internal object LxmfOpportunisticSender {

    const val DEFAULT_OPPORTUNISTIC_TIMEOUT_MS = 4_000L
    const val DEFAULT_DIRECT_LINK_TIMEOUT_MS = 10_000L
    const val MAX_HOP_SCALED_OPPORTUNISTIC_TIMEOUT_MS = 12_000L
    const val MAX_HOP_SCALED_DIRECT_LINK_TIMEOUT_MS = 20_000L

    fun effectiveOpportunisticTimeoutMs(hops: Int?, requestedTimeoutMs: Long): Long {
        if (requestedTimeoutMs != DEFAULT_OPPORTUNISTIC_TIMEOUT_MS || hops == null || hops <= 2) {
            return requestedTimeoutMs
        }
        return maxOf(requestedTimeoutMs, minOf(MAX_HOP_SCALED_OPPORTUNISTIC_TIMEOUT_MS, hops.toLong() * 2_000L))
    }

    fun effectiveDirectLinkTimeoutMs(hops: Int?, requestedTimeoutMs: Long): Long {
        if (requestedTimeoutMs != DEFAULT_DIRECT_LINK_TIMEOUT_MS || hops == null || hops <= 5) {
            return requestedTimeoutMs
        }
        return maxOf(requestedTimeoutMs, minOf(MAX_HOP_SCALED_DIRECT_LINK_TIMEOUT_MS, hops.toLong() * 2_000L))
    }

    suspend fun sendEphemeral(
        transport: RnsTransport,
        senderIdentity: RnsIdentity,
        deliveryDestHash: ByteArray,
        destinationHash16: ByteArray,
        fields: Map<Int, Any?>,
        recipientIdentityHint: RnsIdentity?,
    ): Boolean {
        if (!transport.pathTable.hasPath(destinationHash16)) return false
        val recipientId = recipientIdentityHint ?: transport.pathTable.recallIdentity(destinationHash16) ?: return false
        val msg = LxmfMessage(
            destinationHash = destinationHash16.copyOf(),
            sourceHash = deliveryDestHash.copyOf(),
            timestampSeconds = System.currentTimeMillis() / 1000.0,
            title = "",
            content = "",
            fields = fields,
        )
        val packed = LxmfCodec.packDirect(msg, senderIdentity)
        if (packed.opportunisticSize > 300) return false
        val encrypted = recipientId.encrypt(packed.opportunisticBytes, transport.pathTable.recallRatchet(destinationHash16))
        if (encrypted.size + RnsConstants.HEADER_MINSIZE > RnsConstants.MTU) return false
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            destinationType = RnsConstants.DEST_SINGLE,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = destinationHash16,
            context = RnsConstants.CONTEXT_NONE,
            data = encrypted,
        )
        return transport.sendPacket(pkt)
    }

    suspend fun sendPacketProof(
        transport: RnsTransport,
        identity: RnsIdentity,
        packet: RnsPacket,
        interfaceId: String?,
    ) {
        val pktHash = packet.packetHash()
        val proofDestHash = pktHash.copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES)
        val sig = identity.sign(pktHash)
        val proofData = ByteArray(pktHash.size + sig.size).apply {
            System.arraycopy(pktHash, 0, this, 0, pktHash.size)
            System.arraycopy(sig, 0, this, pktHash.size, sig.size)
        }
        transport.sendPacket(
            RnsPacket(
                headerType = RnsConstants.HEADER_1,
                destinationType = RnsConstants.DEST_SINGLE,
                packetType = RnsConstants.PKT_PROOF,
                destinationHash = proofDestHash,
                data = proofData,
            ),
            preferredInterfaceId = interfaceId,
        )
    }
}
