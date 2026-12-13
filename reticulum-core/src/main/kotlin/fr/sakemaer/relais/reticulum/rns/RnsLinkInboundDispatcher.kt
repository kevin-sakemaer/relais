package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack

/**
 * Inbound packet context router for [RnsLink].
 */
internal object RnsLinkInboundDispatcher {

    suspend fun dispatchInboundDataPacket(
        link: RnsLink,
        packet: RnsPacket,
        interfaceId: String,
    ) {
        if (packet.context == RnsConstants.CONTEXT_KEEPALIVE) {
            if (packet.data.isNotEmpty() && (packet.data[0].toInt() and 0xFF) == 0xFF) {
                val reply = RnsPacket(
                    headerType = RnsConstants.HEADER_1,
                    destinationType = RnsConstants.DEST_LINK,
                    packetType = RnsConstants.PKT_DATA,
                    destinationHash = link.linkId,
                    context = RnsConstants.CONTEXT_KEEPALIVE,
                    data = byteArrayOf(0xFE.toByte()),
                )
                link.transport.sendPacket(reply, interfaceId)
            }
            return
        }
        if (packet.context == RnsConstants.CONTEXT_RESOURCE) {
            // Per RNS Packet.py / Resource.py: stream is already encrypted as a whole; individual parts are raw.
            link.onResourcePacket?.invoke(RnsConstants.CONTEXT_RESOURCE, packet.data)
            return
        }
        val plaintext = link.decryptBytes(packet.data) ?: return
        if (!link.isInitiator && link.state == RnsLink.State.HANDSHAKE &&
            packet.context != RnsConstants.CONTEXT_LRRTT &&
            packet.context != RnsConstants.CONTEXT_LINKCLOSE
        ) {
            link.activateResponderFromRtt(0.05, interfaceId)
        }

        when (packet.context) {
            RnsConstants.CONTEXT_LRRTT -> {
                if (!link.isInitiator && link.state == RnsLink.State.HANDSHAKE) {
                    val rttVal = (MinimalMsgPack.unpack(plaintext) as? Number)?.toDouble() ?: 0.05
                    link.activateResponderFromRtt(rttVal, interfaceId)
                }
            }
            RnsConstants.CONTEXT_LINKIDENTIFY -> {
                val id = RnsLinkWireCodec.verifyIdentifyPayload(link.linkId, plaintext)
                if (id != null) {
                    link.setRemoteIdentityFromIdentify(id)
                }
            }
            RnsConstants.CONTEXT_LINKCLOSE -> {
                if (plaintext.contentEquals(link.linkId)) {
                    link.closeLocalOnly()
                }
            }
            RnsConstants.CONTEXT_REQUEST -> {
                val unpacked = runCatching { MinimalMsgPack.unpack(plaintext) }.getOrNull() as? List<*> ?: return
                if (unpacked.size < 3) return
                val pathHash = unpacked[1] as? ByteArray ?: return
                val reqData = unpacked[2]
                val respPayload = link.onRequest?.invoke("", pathHash, reqData)
                val reqId = packet.truncatedHash()
                val packedResp = MinimalMsgPack.pack(listOf(reqId, respPayload))
                if (packedResp.size <= 380) {
                    link.sendEncrypted(RnsConstants.CONTEXT_RESPONSE, packedResp, interfaceId)
                } else {
                    link.transport.launchLinkTask {
                        runCatching { RnsResourceSender(link, packedResp).send(timeoutMs = 30_000L) }
                    }
                }
            }
            RnsConstants.CONTEXT_RESPONSE -> {
                val unpacked = runCatching { MinimalMsgPack.unpack(plaintext) }.getOrNull() as? List<*> ?: return
                link.completePendingRequestFromResource(unpacked)
            }
            RnsConstants.CONTEXT_CHANNEL -> {
                val msg = RnsLinkWireCodec.decodeChannelEnvelope(plaintext) ?: return
                link.onChannelMessage?.invoke(msg)
            }
            RnsConstants.CONTEXT_RESOURCE,
            RnsConstants.CONTEXT_RESOURCE_ADV,
            RnsConstants.CONTEXT_RESOURCE_REQ,
            RnsConstants.CONTEXT_RESOURCE_HMU,
            RnsConstants.CONTEXT_RESOURCE_PRF,
            RnsConstants.CONTEXT_RESOURCE_ICL,
            RnsConstants.CONTEXT_RESOURCE_RCL -> {
                link.onResourcePacket?.invoke(packet.context, plaintext)
            }
            else -> {
                link.onPacket?.invoke(packet.context, plaintext)
                link.onPacketWithRaw?.invoke(packet, plaintext)
            }
        }
    }
}
