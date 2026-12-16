package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.reticulum.crypto.Ed25519
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Initiator and responder Diffie-Hellman handshake coordinator for [RnsLink].
 */
internal object RnsLinkHandshakeCoordinator {

    suspend fun establish(link: RnsLink, timeoutMs: Long): Boolean {
        check(link.isInitiator) { "Only initiator can call establish()" }
        link.markHandshakeStarted()
        val edPub = link.initiatorEd25519Public32 ?: error("Missing ephemeral Ed25519 public key")

        val effectiveLrCost = RnsLinkWireCodec.computeEffectiveLinkRequestCost(link.transport, link.destinationHash)
        if (effectiveLrCost > 0.0) {
            val stampMaterial = ByteArray(48).apply {
                System.arraycopy(link.destinationHash, 0, this, 0, 16)
                System.arraycopy(edPub, 0, this, 16, 32)
            }
            if (!RnsStamps.stampValid(link.currentX25519Pair.publicKey, effectiveLrCost, stampMaterial)) {
                val stamped = RnsStamps.generateStampedKey(
                    material = stampMaterial,
                    targetCost = effectiveLrCost,
                    timeoutMs = minOf(timeoutMs, 15_000L),
                )
                if (stamped == null) {
                    link.close()
                    return false
                }
                link.replaceX25519Pair(stamped.keyPair)
            }
        }

        val requestedMtu = link.transport.resolvePreferredLinkMtu(link.destinationHash, link.currentAttachedInterfaceId)
        val payload = RnsLinkWireCodec.buildLinkRequestPayload(link.currentX25519Pair.publicKey, edPub, requestedMtu)
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_SINGLE,
            packetType = RnsConstants.PKT_LINKREQUEST,
            destinationHash = link.destinationHash,
            context = RnsConstants.CONTEXT_NONE,
            data = payload,
        )
        link.registerWithComputedId(RnsLink.computeLinkIdFromRequest(pkt))
        link.transport.sendPacket(pkt, link.currentAttachedInterfaceId)

        val ok = withTimeoutOrNull(timeoutMs) { link.awaitHandshakeCompletion() } == true
        if (!ok && link.state != RnsLink.State.ACTIVE) {
            link.close()
        }
        return ok
    }

    suspend fun onLrProof(link: RnsLink, packet: RnsPacket, interfaceId: String) {
        if (!link.isInitiator || link.state != RnsLink.State.HANDSHAKE) return
        val data = packet.data
        if (data.size < 64 + 32) return
        val signature = data.copyOfRange(0, 64)
        val respEphXPub = data.copyOfRange(64, 96)
        val signalling = if (data.size >= 99) data.copyOfRange(96, 99) else ByteArray(0)

        val peerId = link.peerIdentityHint ?: link.transport.pathTable.recallIdentity(link.destinationHash) ?: return
        val signedData = RnsLinkWireCodec.buildProofSignedData(link.linkId, respEphXPub, peerId.ed25519Public32, signalling)
        if (!Ed25519.verify(peerId.ed25519Public32, signedData, signature)) return

        val derived = RnsLinkWireCodec.deriveSessionKey64(link.currentX25519Pair.privateKey, respEphXPub, link.linkId) ?: return
        link.transport.pathTable.recordLinkProofPath(
            destHash = link.destinationHash,
            hops = packet.hops.coerceAtLeast(1),
            interfaceId = interfaceId,
            preferDirectLocal = link.transport.isDirectLocalInterface(interfaceId),
        )
        val ifaceMaxMtu = link.transport.interfaceHwMtu(interfaceId).coerceIn(RnsConstants.MTU, RnsConstants.MAX_LINK_MTU)
        val confirmedMtu = RnsLinkWireCodec.decodeSignalling(signalling)?.first ?: RnsConstants.MTU
        val negotiatedMtu = minOf(confirmedMtu, ifaceMaxMtu)
        val rtt = link.activateInitiatorFromProof(derived, peerId, interfaceId)
        link.updateNegotiatedMtu(negotiatedMtu)
        link.transport.linkMetrics.record(link.destinationHash, negotiatedMtu, (rtt * 1000.0).toLong().coerceAtLeast(0L))
        link.sendEncrypted(RnsConstants.CONTEXT_LRRTT, MinimalMsgPack.pack(rtt), preferredIface = interfaceId)
        link.startInitiatorKeepaliveLoop()
        link.notifyEstablishedFromHandshake()
    }

    suspend fun acceptHandshakeAndSendProof(
        link: RnsLink,
        requestPacket: RnsPacket,
        responderIdentity: RnsIdentity,
        interfaceId: String,
    ) {
        val data = requestPacket.data
        if (data.size < 64) return
        val initEphXPub = data.copyOfRange(0, 32)
        val rawSignalling = if (data.size >= 67) data.copyOfRange(64, 67) else ByteArray(0)
        val ifaceMaxMtu = link.transport.interfaceHwMtu(interfaceId).coerceIn(RnsConstants.MTU, RnsConstants.MAX_LINK_MTU)
        val signalling = RnsLinkWireCodec.decodeSignalling(rawSignalling)?.let { (reqMtu, reqMode) ->
            val confirmedMtu = reqMtu.coerceIn(RnsConstants.MTU, ifaceMaxMtu)
            link.updateNegotiatedMtu(confirmedMtu)
            RnsLinkWireCodec.encodeSignallingBytes(confirmedMtu, reqMode)
        } ?: ByteArray(0)

        val derived = RnsLinkWireCodec.deriveSessionKey64(link.currentX25519Pair.privateKey, initEphXPub, link.linkId) ?: return
        if (!link.recordResponderSessionKey(derived)) {
            link.closeLocalOnly()
            return
        }

        val signedData = RnsLinkWireCodec.buildProofSignedData(
            link.linkId,
            link.currentX25519Pair.publicKey,
            responderIdentity.ed25519Public32,
            signalling,
        )
        val sig = responderIdentity.sign(signedData)
        val proofData = RnsLinkWireCodec.buildProofData(sig, link.currentX25519Pair.publicKey, signalling)
        val proofPkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_LINK,
            packetType = RnsConstants.PKT_PROOF,
            destinationHash = link.linkId,
            context = RnsConstants.CONTEXT_LRPROOF,
            data = proofData,
        )
        link.transport.sendPacket(proofPkt, interfaceId)
    }
}
