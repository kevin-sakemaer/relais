package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsResourceConstants
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsResourceSender
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

/**
 * Spec-compliant LXMF Propagation Node sync client (`lxmf.propagation` `/get` 3-step protocol:
 * 1. Inventory `[null, null]` -> available `[transient_id, size]` pairs
 * 2. Fetch `[wants, [], transferLimit]` -> delivered via inline response or Resource
 * 3. ACK/Purge `[null, haves]` -> tells node to purge fetched transient IDs).
 */
class PropagationSyncClient(
    private val router: LxmfRouter,
) {
    data class SyncOutcome(
        val success: Boolean,
        val fetchedCount: Int,
        val error: String? = null,
    )

    suspend fun syncMessages(
        propagationDestHash: ByteArray,
        maxTransferKb: Int = 512,
        timeoutMs: Long = 25_000L,
        pathTimeoutMs: Long = 3_000L,
        linkTimeoutMs: Long = 8_000L,
        requestTimeoutMs: Long = 15_000L,
    ): SyncOutcome {
        val transport = router.transport
        var pnId: RnsIdentity? = transport.pathTable.recallIdentity(propagationDestHash)
        if (pnId == null) {
            transport.requestPath(propagationDestHash)
            var waited = 0L
            while (waited < pathTimeoutMs && pnId == null) {
                delay(100L)
                waited += 100L
                pnId = transport.pathTable.recallIdentity(propagationDestHash)
            }
        }
        if (pnId == null) {
            return SyncOutcome(success = false, fetchedCount = 0, error = "Propagation node identity unknown")
        }

        val hadCachedPath = transport.pathTable.hasPath(propagationDestHash)
        var link = RnsLink.createOutbound(transport, propagationDestHash, pnId)
        try {
            var established = link.establish(timeoutMs = minOf(linkTimeoutMs, 5_000L))
            if (!established && hadCachedPath) {
                link.close()
                transport.pathTable.invalidatePath(propagationDestHash)
                transport.requestPath(propagationDestHash)
                var retryWait = 0L
                val retryCap = minOf(linkTimeoutMs, 5_000L)
                while (retryWait < retryCap && !transport.pathTable.hasPath(propagationDestHash)) {
                    delay(100L)
                    retryWait += 100L
                }
                link = RnsLink.createOutbound(transport, propagationDestHash, pnId)
                established = link.establish(timeoutMs = linkTimeoutMs)
            }
            if (!established) {
                return SyncOutcome(success = false, fetchedCount = 0, error = "Unable to establish link to propagation node")
            }
            if (!link.identify(router.identity)) {
                return SyncOutcome(success = false, fetchedCount = 0, error = "Link identify failed")
            }
            delay(80L)

            val legacyResourceChannel = Channel<Any?>(Channel.UNLIMITED)
            val receiver = RnsResourceReceiver(link) { _, bytes ->
                val unpacked = runCatching { MinimalMsgPack.unpack(bytes) }.getOrNull()
                if (!link.completePendingRequestFromResource(unpacked)) {
                    if (unpacked != null) {
                        legacyResourceChannel.trySend(unpacked)
                    }
                }
            }
            link.onResourcePacket = { ctx, plaintext ->
                receiver.handlePacket(ctx, plaintext)
            }

            // Phase 1: Inventory `[null, null]`
            val listResp = link.request("/get", listOf<Any?>(null, null), timeoutMs = requestTimeoutMs)
                ?: legacyResourceChannel.tryReceive().getOrNull()
            if (listResp is Number) {
                val code = listResp.toLong()
                return if (code == 0L) {
                    SyncOutcome(success = true, fetchedCount = 0)
                } else {
                    SyncOutcome(
                        success = false,
                        fetchedCount = 0,
                        error = "Propagation node rejected request (0x${code.toString(16)})",
                    )
                }
            }
            val availableEntries = listResp as? List<*>
                ?: return SyncOutcome(success = false, fetchedCount = 0, error = "No inventory response from propagation node")
            if (availableEntries.isEmpty()) {
                return SyncOutcome(success = true, fetchedCount = 0)
            }

            val maxBytes = maxTransferKb.toLong() * 1024L
            var plannedBytes = 0L
            val wants = ArrayList<ByteArray>()
            for (entry in availableEntries) {
                when (entry) {
                    is ByteArray -> wants.add(entry)
                    is List<*> -> {
                        val tid = entry.getOrNull(0) as? ByteArray ?: continue
                        val size = (entry.getOrNull(1) as? Number)?.toLong() ?: 0L
                        if (wants.isEmpty() || plannedBytes + size <= maxBytes) {
                            if (size <= RnsResourceConstants.MAX_SPLIT_TOTAL_BYTES.toLong()) {
                                wants.add(tid)
                                plannedBytes += size
                            }
                        }
                    }
                }
            }
            if (wants.isEmpty()) {
                return SyncOutcome(success = true, fetchedCount = 0)
            }

            // Phase 2: Fetch `[wants, [], transferLimit]`
            val fetchTimeoutMs = maxOf(
                timeoutMs,
                RnsResourceSender.computeTransferTimeoutMs(
                    plannedBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                ),
            )
            val fetchResp = link.request(
                "/get",
                listOf<Any?>(wants, emptyList<ByteArray>(), maxTransferKb),
                timeoutMs = fetchTimeoutMs,
            ) ?: legacyResourceChannel.tryReceive().getOrNull()

            if (fetchResp is Number) {
                val code = fetchResp.toLong()
                return if (code == 0L) {
                    SyncOutcome(success = true, fetchedCount = 0)
                } else {
                    SyncOutcome(
                        success = false,
                        fetchedCount = 0,
                        error = "Propagation fetch rejected (0x${code.toString(16)})",
                    )
                }
            }

            val rawList = fetchResp as? List<*> ?: return SyncOutcome(success = true, fetchedCount = 0)
            var count = 0
            val ackHashes = ArrayList<ByteArray>()
            for (item in rawList) {
                val blob = item as? ByteArray ?: continue
                if (blob.size < 16 + 32) continue
                val dest = blob.copyOfRange(0, 16)
                if (!dest.contentEquals(router.deliveryDestHash)) continue

                var decryptedBody = router.identity.decrypt(blob.copyOfRange(16, blob.size))
                var tid = RelaisCryptoPrimitives.sha256(blob)
                if (decryptedBody == null && blob.size > 16 + 32 + 32) {
                    val stripped = blob.copyOfRange(0, blob.size - 32)
                    decryptedBody = router.identity.decrypt(stripped.copyOfRange(16, stripped.size))
                    if (decryptedBody != null) {
                        tid = RelaisCryptoPrimitives.sha256(stripped)
                    }
                }
                if (decryptedBody == null) continue

                val fullLxm = ByteArray(16 + decryptedBody.size).apply {
                    System.arraycopy(dest, 0, this, 0, 16)
                    System.arraycopy(decryptedBody, 0, this, 16, decryptedBody.size)
                }
                router.emitUnpackedPropagatedMessage(fullLxm)
                ackHashes.add(tid)
                count++
            }

            // Phase 3: ACK / Purge `[null, haves]`
            if (ackHashes.isNotEmpty()) {
                runCatching {
                    link.request("/get", listOf<Any?>(null, ackHashes), timeoutMs = 8_000L)
                }
            }
            return SyncOutcome(success = true, fetchedCount = count)
        } finally {
            link.close()
        }
    }
}
