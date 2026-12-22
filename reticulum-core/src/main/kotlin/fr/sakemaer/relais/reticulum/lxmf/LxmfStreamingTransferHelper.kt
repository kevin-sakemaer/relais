package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsResourceFileStream
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsStamps
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import java.io.File
import java.util.UUID

/**
 * Streamed outbound and inbound LXMF resource transfer orchestration backed by temporary disk files.
 */
internal object LxmfStreamingTransferHelper {

    private const val PROPAGATED_READ_CAP_BYTES = 4L * 1024L * 1024L

    suspend fun sendStreamedMessage(
        transport: RnsTransport,
        identity: RnsIdentity,
        deliveryDestHash: ByteArray,
        destinationHash16: ByteArray,
        title: String,
        content: String,
        fields: Map<Int, Any?>,
        recipientIdentityHint: RnsIdentity?,
        preferDirectLink: Boolean,
        allowPropagatedFallback: Boolean,
        onMessageHashComputed: ((String) -> Unit)?,
        directLinkTimeoutMs: Long,
        onProgress: ((Float) -> Unit)?,
        spoolDir: File?,
        lastPeerActivityMs: MutableMap<String, Long>,
        cachedPathTimeout: (Int, Long) -> Long,
        refreshPathAfterInvalidate: suspend (ByteArray, Long) -> Unit,
        propagationNodesProvider: () -> List<ByteArray>,
        log: (String) -> Unit,
        onPropagationDeliveryResult: ((ByteArray, Boolean) -> Unit)?,
    ): LxmfRouter.SendResult {
        val dir = (spoolDir ?: File(System.getProperty("java.io.tmpdir"), "relais_lxmf_tx")).apply { mkdirs() }
        val txFile = File(dir, "lxmf_tx_${UUID.randomUUID()}.lxm")
        try {
            val recipientId = recipientIdentityHint ?: transport.pathTable.recallIdentity(destinationHash16)
            val msg = LxmfMessage(
                destinationHash = destinationHash16.copyOf(),
                sourceHash = deliveryDestHash.copyOf(),
                timestampSeconds = System.currentTimeMillis() / 1000.0,
                title = title,
                content = content,
                fields = fields,
            )
            var packed = LxmfStreamingCodec.packDirectToFile(msg, identity, txFile)
            val peerLxmfStampCost = transport.pathTable.recallLxmfStampCostExact(destinationHash16)
            if (peerLxmfStampCost != null && peerLxmfStampCost > 0.0) {
                val stamped = RnsStamps.generateStamp(
                    material = packed.messageHash,
                    targetCost = peerLxmfStampCost,
                    stampSize = RnsConstants.LXMF_STAMP_LENGTH,
                    timeoutMs = 15_000L,
                )
                if (stamped != null) {
                    log("Generated streamed LXMF stamp cost=$peerLxmfStampCost v=${stamped.value}")
                    LxmfStreamingCodec.appendStampInPlace(txFile, stamped.stamp)
                    packed = packed.copy(totalBytes = txFile.length())
                }
            }
            val msgHashHex = RelaisCryptoPrimitives.toHexLower(packed.messageHash)
            onMessageHashComputed?.invoke(msgHashHex)
            val destHex = RelaisCryptoPrimitives.toHexLower(destinationHash16)

            if (recipientId != null) {
                suspend fun attemptDirect(establishTimeoutMs: Long): Boolean {
                    val link = RnsLink.createOutbound(transport, destinationHash16, recipientId)
                    return try {
                        log("Direct streamed link -> ${msgHashHex.take(8)} (${packed.totalBytes}B)")
                        if (link.establish(timeoutMs = establishTimeoutMs)) {
                            val sent = RnsResourceFileStream.sendAllFromFile(link, txFile, onProgress = onProgress)
                            log("Direct streamed outcome=$sent")
                            if (sent) lastPeerActivityMs[destHex] = System.currentTimeMillis()
                            sent
                        } else false
                    } finally {
                        link.close()
                    }
                }

                val cachedPath = transport.pathTable.getPath(destinationHash16)
                val effDirectMs = LxmfOpportunisticSender.effectiveDirectLinkTimeoutMs(cachedPath?.hops, directLinkTimeoutMs)
                if (cachedPath != null) {
                    if (attemptDirect(cachedPathTimeout(cachedPath.hops, effDirectMs))) {
                        return LxmfRouter.SendResult(msgHashHex, LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT)
                    }
                    log("Direct streamed failed via cached path ${cachedPath.interfaceId}; refreshing")
                    transport.pathTable.invalidatePath(destinationHash16)
                    refreshPathAfterInvalidate(destinationHash16, minOf(effDirectMs, 5_000L))
                    onProgress?.invoke(0f)
                    if (attemptDirect(effDirectMs)) {
                        return LxmfRouter.SendResult(msgHashHex, LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT)
                    }
                } else {
                    refreshPathAfterInvalidate(destinationHash16, minOf(effDirectMs, 5_000L))
                    if (attemptDirect(effDirectMs)) {
                        return LxmfRouter.SendResult(msgHashHex, LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT)
                    }
                }
            } else {
                log("No recipientId for streamed ${destHex.take(8)}")
            }

            if (allowPropagatedFallback && !preferDirectLink && txFile.length() <= PROPAGATED_READ_CAP_BYTES && recipientId != null) {
                val candidatePns = propagationNodesProvider()
                if (candidatePns.isNotEmpty()) {
                    val fullBytes = txFile.readBytes()
                    val packedMem = LxmfCodec.PackedLxmf(packed.messageHash, packed.signature, fullBytes)
                    val delivered = LxmfPropagationSender.deliverPropagated(
                        transport = transport,
                        candidatePnDests = candidatePns,
                        packed = packedMem,
                        msgHashHex = msgHashHex,
                        recipientId = recipientId,
                        ratchet = transport.pathTable.recallRatchet(destinationHash16),
                        directLinkTimeoutMs = directLinkTimeoutMs,
                        onProgress = onProgress,
                        onPropagationDeliveryResult = onPropagationDeliveryResult,
                        log = log,
                    )
                    if (delivered) {
                        return LxmfRouter.SendResult(msgHashHex, LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED)
                    }
                }
            }
            return LxmfRouter.SendResult(msgHashHex, LxmfRouter.DeliveryOutcome.FAILED_NO_PATH)
        } finally {
            runCatching { txFile.delete() }
        }
    }

    fun createSplitFirstSegmentCheck(allowAttachmentsFromSender: ((String) -> Boolean)?): ((ByteArray) -> Boolean)? {
        val cb = allowAttachmentsFromSender ?: return null
        return { firstSeg ->
            if (firstSeg.size >= 32) {
                val srcHex = RelaisCryptoPrimitives.toHexLower(firstSeg.copyOfRange(16, 32))
                cb(srcHex)
            } else true
        }
    }

    fun unpackCompletedFile(
        file: File,
        spoolDir: File?,
        transport: RnsTransport,
        allowAttachmentsFromSender: ((String) -> Boolean)?,
    ): LxmfMessage? = try {
        LxmfStreamingCodec.unpackDirectFromFile(
            lxmfFile = file,
            spoolDir = spoolDir,
            senderIdentityResolver = { src -> transport.pathTable.recallIdentity(src) },
            allowAttachmentsForSender = allowAttachmentsFromSender,
        )
    } finally {
        runCatching { file.delete() }
    }

    fun stripUntrustedAttachmentsIfNeeded(
        msg: LxmfMessage,
        allowAttachmentsFromSender: ((String) -> Boolean)?,
    ): LxmfMessage {
        val cb = allowAttachmentsFromSender ?: return msg
        if (cb(msg.sourceHex.lowercase())) return msg
        val filtered = msg.fields.filterKeys {
            it != LxmfConstants.FIELD_FILE_ATTACHMENTS &&
                it != LxmfConstants.FIELD_IMAGE &&
                it != LxmfConstants.FIELD_AUDIO
        }
        return if (filtered.size == msg.fields.size) msg else msg.copy(fields = filtered)
    }

    internal fun recordInboundLinkMetrics(transport: RnsTransport, link: RnsLink, peerDest16: ByteArray) {
        val rttSec = link.rttSeconds
        if (peerDest16.size != RnsConstants.TRUNCATED_HASH_BYTES || rttSec <= 0.0) return
        transport.linkMetrics.record(peerDest16, link.mtu, (rttSec * 1000.0).toLong().coerceAtLeast(1L))
    }

    fun createResourceReceiver(
        link: RnsLink,
        spoolDir: File?,
        transport: RnsTransport,
        allowAttachmentsFromSender: ((String) -> Boolean)?,
        deliverInboundIfNew: (LxmfMessage, String) -> Boolean,
        log: (String) -> Unit,
    ): RnsResourceReceiver = RnsResourceReceiver(
        link = link,
        spoolDir = spoolDir,
        onCompletedFile = { _, file ->
            val msg = unpackCompletedFile(file, spoolDir, transport, allowAttachmentsFromSender)
            if (msg != null) {
                if (msg.signatureValid) recordInboundLinkMetrics(transport, link, msg.sourceHash)
                deliverInboundIfNew(msg, "resource-stream")
            } else log("RX streamed resource unpack null")
        },
        onSplitFirstSegmentCheck = createSplitFirstSegmentCheck(allowAttachmentsFromSender),
        onCompleted = { _, data ->
            val raw = LxmfCodec.unpackDirect(data) { src -> transport.pathTable.recallIdentity(src) }
            val msg = raw?.let { stripUntrustedAttachmentsIfNeeded(it, allowAttachmentsFromSender) }
            if (msg != null) {
                if (msg.signatureValid) recordInboundLinkMetrics(transport, link, msg.sourceHash)
                deliverInboundIfNew(msg, "resource")
            } else log("RX resource unpackDirect null (${data.size}B)")
        },
    ).apply { onLog = log }
}
