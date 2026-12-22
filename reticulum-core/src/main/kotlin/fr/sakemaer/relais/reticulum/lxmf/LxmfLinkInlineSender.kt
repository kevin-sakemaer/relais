package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.reticulum.crypto.Ed25519
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends inline (`<= 380` byte) LXMF/propagation payloads over an active [RnsLink] and
 * awaits cryptographic packet proof (explicit 96-byte or RNS implicit 64-byte link proof)
 * before allowing the caller to tear down the link.
 */
internal object LxmfLinkInlineSender {

    suspend fun sendAndAwaitProof(
        transport: RnsTransport,
        link: RnsLink,
        payload: ByteArray,
        timeoutBaseMs: Long,
        failOnInboundPacket: Boolean = false,
        onProgress: ((Float) -> Unit)? = null,
    ): Boolean {
        if (link.state != RnsLink.State.ACTIVE) return false
        val encrypted = link.encryptBytes(payload) ?: return false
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
        val outcome = CompletableDeferred<Boolean>()
        val explicitListener: (ByteArray) -> Unit = { proved ->
            if (proved.contentEquals(proofHash)) {
                outcome.complete(true)
            }
        }
        val prevClosed = link.onClosed
        val prevOnPacket = link.onPacket
        link.onClosed = {
            outcome.complete(false)
            prevClosed?.invoke()
        }
        if (failOnInboundPacket) {
            link.onPacket = { ctx, data ->
                outcome.complete(false)
                prevOnPacket?.invoke(ctx, data)
            }
        }

        transport.addProofListener(explicitListener)
        return try {
            coroutineScope {
                val implicitJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    transport.proofs.collect { evt ->
                        val p = evt.packet
                        if (p.destinationType == RnsConstants.DEST_LINK &&
                            p.context == RnsConstants.CONTEXT_NONE &&
                            p.destinationHash.contentEquals(link.linkId) &&
                            p.data.size == RnsConstants.SIGNATURE_BYTES
                        ) {
                            val peerPub = link.remoteIdentity?.ed25519Public32
                                ?: transport.pathTable.recallIdentity(link.destinationHash)?.ed25519Public32
                            if (peerPub != null && Ed25519.verify(peerPub, proofHash, p.data)) {
                                outcome.complete(true)
                            }
                        }
                    }
                }
                try {
                    if (!transport.sendPacket(pkt, link.currentAttachedInterfaceId)) {
                        false
                    } else {
                        val awaitCapMs = timeoutBaseMs.coerceIn(500L, LxmfOpportunisticSender.MAX_HOP_SCALED_DIRECT_LINK_TIMEOUT_MS)
                        val proved = withTimeoutOrNull(awaitCapMs) { outcome.await() } == true
                        if (proved) {
                            onProgress?.invoke(1f)
                        }
                        proved
                    }
                } finally {
                    implicitJob.cancel()
                }
            }
        } finally {
            transport.removeProofListener(explicitListener)
            link.onClosed = prevClosed
            if (failOnInboundPacket) {
                link.onPacket = prevOnPacket
            }
        }
    }
}
