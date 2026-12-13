package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsResourceSender
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Handles stamped LXMF propagation deposit, multi-segment resource transfer, and proof verification
 * against primary and backup Propagation Nodes.
 */
internal object LxmfPropagationSender {

    suspend fun deliverPropagated(
        transport: RnsTransport,
        candidatePnDests: List<ByteArray>,
        packed: LxmfCodec.PackedLxmf,
        msgHashHex: String,
        recipientId: RnsIdentity,
        ratchet: ByteArray?,
        directLinkTimeoutMs: Long,
        onProgress: ((Float) -> Unit)?,
        onPropagationDeliveryResult: ((ByteArray, Boolean) -> Unit)?,
        log: (String) -> Unit,
    ): Boolean {
        for (pnDest in candidatePnDests) {
            val pnHex = RelaisCryptoPrimitives.toHexLower(pnDest)
            var pnId = transport.pathTable.recallIdentity(pnDest)
            var pnStampCost = transport.pathTable.recallPropagationStampCostExact(pnDest)
            if (pnId == null || pnStampCost == null) {
                transport.requestPath(pnDest)
                val waitCapMs = minOf(directLinkTimeoutMs, 3_000L)
                var waitedMs = 0L
                while (waitedMs < waitCapMs && (pnId == null || pnStampCost == null)) {
                    delay(100L)
                    waitedMs += 100L
                    pnId = transport.pathTable.recallIdentity(pnDest)
                    pnStampCost = transport.pathTable.recallPropagationStampCostExact(pnDest)
                }
            }
            if (pnId == null) {
                onPropagationDeliveryResult?.invoke(pnDest, false)
                continue
            }

            pnStampCost = transport.pathTable.recallPropagationStampCostExact(pnDest)
            val propBytes = LxmfCodec.packPropagatedStamped(
                packedDirect = packed,
                recipientIdentity = recipientId,
                recipientRatchetPub32 = ratchet,
                propagationStampCost = pnStampCost,
            )
            if (propBytes == null) {
                log("Propagation stamp generation failed for ${pnHex.take(8)}")
                onPropagationDeliveryResult?.invoke(pnDest, false)
                continue
            }

            val pnCachedPath = transport.pathTable.getPath(pnDest)
            val delivered = if (pnCachedPath != null) {
                if (attemptDeposit(transport, pnDest, pnId, propBytes, minOf(directLinkTimeoutMs, 6_000L), onProgress)) {
                    true
                } else {
                    transport.pathTable.invalidatePath(pnDest)
                    refreshPnPath(transport, pnDest, minOf(directLinkTimeoutMs, 2_500L))
                    attemptDeposit(transport, pnDest, pnId, propBytes, directLinkTimeoutMs, onProgress)
                }
            } else {
                attemptDeposit(transport, pnDest, pnId, propBytes, directLinkTimeoutMs, onProgress)
            }

            if (delivered) {
                log("Propagated ${msgHashHex.take(8)} via ${pnHex.take(8)}")
                onPropagationDeliveryResult?.invoke(pnDest, true)
                return true
            }
            log("Propagated delivery failed via ${pnHex.take(8)}")
            onPropagationDeliveryResult?.invoke(pnDest, false)
        }
        return false
    }

    private suspend fun refreshPnPath(transport: RnsTransport, pnDest: ByteArray, waitCapMs: Long) {
        transport.requestPath(pnDest)
        var waitedMs = 0L
        while (waitedMs < waitCapMs && !transport.pathTable.hasPath(pnDest)) {
            delay(100L)
            waitedMs += 100L
        }
    }

    private suspend fun attemptDeposit(
        transport: RnsTransport,
        pnDest: ByteArray,
        pnId: RnsIdentity,
        propBytes: ByteArray,
        establishTimeoutMs: Long,
        onProgress: ((Float) -> Unit)?,
    ): Boolean {
        val link = RnsLink.createOutbound(transport, pnDest, pnId)
        try {
            if (!link.establish(timeoutMs = establishTimeoutMs)) {
                return false
            }
            if (propBytes.size <= 380) {
                return sendInlineAndAwaitProof(transport, link, propBytes, establishTimeoutMs, onProgress)
            }
            val rejected = CompletableDeferred<Unit>()
            val prevClosed = link.onClosed
            link.onClosed = {
                rejected.complete(Unit)
                prevClosed?.invoke()
            }
            val sent = RnsResourceSender.sendAll(link, propBytes, onProgress = onProgress)
            if (!sent) return false
            val tornDown = rejected.isCompleted || withTimeoutOrNull(150L) {
                rejected.await()
                true
            } == true
            return !tornDown && link.state == RnsLink.State.ACTIVE
        } finally {
            link.close()
        }
    }

    private suspend fun sendInlineAndAwaitProof(
        transport: RnsTransport,
        link: RnsLink,
        propBytes: ByteArray,
        timeoutBaseMs: Long,
        onProgress: ((Float) -> Unit)?,
    ): Boolean {
        if (link.state != RnsLink.State.ACTIVE) return false
        val encrypted = link.encryptBytes(propBytes) ?: return false
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_LINK,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = link.linkId,
            context = RnsConstants.CONTEXT_NONE,
            data = encrypted,
        )
        val proofHash = pkt.packetHash()
        val proofHash16 = proofHash.copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES)
        val outcome = CompletableDeferred<Boolean>()
        val listener: (ByteArray) -> Unit = { proved ->
            if (proved.contentEquals(proofHash) || proved.contentEquals(proofHash16)) {
                outcome.complete(true)
            }
        }
        val prevClosed = link.onClosed
        link.onClosed = {
            outcome.complete(false)
            prevClosed?.invoke()
        }
        link.onPacket = { _, _ ->
            outcome.complete(false)
        }
        transport.addProofListener(listener)
        return try {
            if (!transport.sendPacket(pkt, link.currentAttachedInterfaceId)) {
                false
            } else {
                val awaitCapMs = minOf(maxOf(timeoutBaseMs, 4_000L), 10_000L)
                val proved = withTimeoutOrNull(awaitCapMs) { outcome.await() } == true
                if (proved) {
                    onProgress?.invoke(1f)
                }
                proved
            }
        } finally {
            transport.removeProofListener(listener)
        }
    }
}
