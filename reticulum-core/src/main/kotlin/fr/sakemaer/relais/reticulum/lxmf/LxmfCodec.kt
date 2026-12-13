package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.Ed25519
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsStamps
import java.security.MessageDigest

/**
 * LXMF wire encoder & decoder (Opportunistic, Direct, and Propagated delivery).
 */
object LxmfCodec {

    const val DEFAULT_PROPAGATION_STAMP_COST = 16.0
    const val MIN_PROPAGATION_STAMP_COST = 1.0

    fun packDirect(
        message: LxmfMessage,
        sourceIdentity: RnsIdentity,
    ): PackedLxmf {
        require(sourceIdentity.hasPrivateKey) { "Source identity must hold private key" }
        require(message.destinationHash.size == 16 && message.sourceHash.size == 16) {
            "LXMF destinationHash and sourceHash must be 16 bytes"
        }
        val fieldsForPack = LinkedHashMap<Int, Any?>(message.fields)
        val payloadCore = listOf<Any?>(
            message.timestampSeconds,
            message.title.toByteArray(Charsets.UTF_8),
            message.content.toByteArray(Charsets.UTF_8),
            fieldsForPack,
        )
        val packedPayloadNoStamp = MinimalMsgPack.pack(payloadCore)
        val sha = MessageDigest.getInstance("SHA-256")
        sha.update(message.destinationHash)
        sha.update(message.sourceHash)
        sha.update(packedPayloadNoStamp)
        val msgHash = sha.digest()
        val signature = sourceIdentity.signParts(
            message.destinationHash,
            message.sourceHash,
            packedPayloadNoStamp,
            msgHash,
        )

        val finalPayload = if (message.stamp != null) {
            MinimalMsgPack.pack(
                listOf<Any?>(
                    message.timestampSeconds,
                    message.title.toByteArray(Charsets.UTF_8),
                    message.content.toByteArray(Charsets.UTF_8),
                    fieldsForPack,
                    message.stamp,
                ),
            )
        } else {
            packedPayloadNoStamp
        }

        val fullBytes = ByteArray(16 + 16 + 64 + finalPayload.size).apply {
            System.arraycopy(message.destinationHash, 0, this, 0, 16)
            System.arraycopy(message.sourceHash, 0, this, 16, 16)
            System.arraycopy(signature, 0, this, 32, 64)
            System.arraycopy(finalPayload, 0, this, 96, finalPayload.size)
        }
        return PackedLxmf(
            messageHash = msgHash,
            signature = signature,
            fullBytes = fullBytes,
        )
    }

    fun packPropagated(
        packedDirect: PackedLxmf,
        recipientIdentity: RnsIdentity,
        recipientRatchetPub32: ByteArray? = null,
        timestampSeconds: Double = System.currentTimeMillis() / 1000.0,
        propagationStamp: ByteArray? = null,
    ): ByteArray {
        val destHash = packedDirect.fullBytes.copyOfRange(0, 16)
        val bodyWithoutDest = packedDirect.fullBytes.copyOfRange(16, packedDirect.fullBytes.size)
        val encrypted = recipientIdentity.encrypt(bodyWithoutDest, recipientRatchetPub32)
        val inner = if (propagationStamp != null) {
            ByteArray(16 + encrypted.size + propagationStamp.size).apply {
                System.arraycopy(destHash, 0, this, 0, 16)
                System.arraycopy(encrypted, 0, this, 16, encrypted.size)
                System.arraycopy(propagationStamp, 0, this, 16 + encrypted.size, propagationStamp.size)
            }
        } else {
            ByteArray(16 + encrypted.size).apply {
                System.arraycopy(destHash, 0, this, 0, 16)
                System.arraycopy(encrypted, 0, this, 16, encrypted.size)
            }
        }
        return MinimalMsgPack.pack(listOf(timestampSeconds, listOf(inner)))
    }

    suspend fun packPropagatedStamped(
        packedDirect: PackedLxmf,
        recipientIdentity: RnsIdentity,
        recipientRatchetPub32: ByteArray? = null,
        timestampSeconds: Double = System.currentTimeMillis() / 1000.0,
        propagationStampCost: Double? = null,
        stampTimeoutMs: Long = 30_000L,
    ): ByteArray? {
        val destHash = packedDirect.fullBytes.copyOfRange(0, 16)
        val bodyWithoutDest = packedDirect.fullBytes.copyOfRange(16, packedDirect.fullBytes.size)
        val encrypted = recipientIdentity.encrypt(bodyWithoutDest, recipientRatchetPub32)
        val transientData = ByteArray(16 + encrypted.size).apply {
            System.arraycopy(destHash, 0, this, 0, 16)
            System.arraycopy(encrypted, 0, this, 16, encrypted.size)
        }
        val transientId = RelaisCryptoPrimitives.sha256(transientData)
        val effectiveCost = (propagationStampCost ?: DEFAULT_PROPAGATION_STAMP_COST)
            .coerceAtLeast(MIN_PROPAGATION_STAMP_COST)
        val stamp = RnsStamps.generateStamp(
            material = transientId,
            targetCost = effectiveCost,
            stampSize = LxmfConstants.STAMP_SIZE,
            timeoutMs = stampTimeoutMs,
        )?.stamp ?: return null
        val inner = ByteArray(transientData.size + stamp.size).apply {
            System.arraycopy(transientData, 0, this, 0, transientData.size)
            System.arraycopy(stamp, 0, this, transientData.size, stamp.size)
        }
        return MinimalMsgPack.pack(listOf(timestampSeconds, listOf(inner)))
    }

    fun unpackOpportunistic(
        destinationHash16: ByteArray,
        opportunisticBytes: ByteArray,
        senderIdentityResolver: (sourceHash16: ByteArray) -> RnsIdentity?,
    ): LxmfMessage? {
        if (destinationHash16.size != 16 || opportunisticBytes.size < 16 + 64 + 4) return null
        val full = ByteArray(16 + opportunisticBytes.size).apply {
            System.arraycopy(destinationHash16, 0, this, 0, 16)
            System.arraycopy(opportunisticBytes, 0, this, 16, opportunisticBytes.size)
        }
        return unpackDirect(full, senderIdentityResolver)
    }

    fun unpackDirect(
        lxmfBytes: ByteArray,
        senderIdentityResolver: (sourceHash16: ByteArray) -> RnsIdentity?,
    ): LxmfMessage? {
        if (lxmfBytes.size < 16 + 16 + 64 + 4) return null
        val destHash = lxmfBytes.copyOfRange(0, 16)
        val sourceHash = lxmfBytes.copyOfRange(16, 32)
        val signature = lxmfBytes.copyOfRange(32, 96)
        val payloadOff = 96
        val payloadLen = lxmfBytes.size - payloadOff

        val unpacked = runCatching { MinimalMsgPack.unpack(lxmfBytes, payloadOff, payloadLen) }.getOrNull() as? List<*> ?: return null
        if (unpacked.size < 4) return null

        val timestamp = (unpacked[0] as? Number)?.toDouble() ?: return null
        val titleBytes = unpacked[1] as? ByteArray ?: (unpacked[1] as? String)?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val contentBytes = unpacked[2] as? ByteArray ?: (unpacked[2] as? String)?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val rawFields = unpacked[3] as? Map<*, *> ?: emptyMap<Any?, Any?>()
        val stamp = if (unpacked.size >= 5) unpacked[4] as? ByteArray else null

        val normalizedFields = LinkedHashMap<Int, Any?>()
        for ((k, v) in rawFields) {
            val intKey = (k as? Number)?.toInt()
                ?: (k as? String)?.toIntOrNull()
                ?: (k as? ByteArray)?.let { String(it, Charsets.UTF_8).toIntOrNull() }
                ?: continue
            normalizedFields[intKey] = v
        }

        // Compute canonical msgHash WITHOUT stamp element
        val sha = MessageDigest.getInstance("SHA-256")
        sha.update(destHash)
        sha.update(sourceHash)
        val packedNoStamp: ByteArray?
        if (unpacked.size > 4) {
            packedNoStamp = MinimalMsgPack.pack(unpacked.subList(0, 4))
            sha.update(packedNoStamp)
        } else {
            packedNoStamp = null
            sha.update(lxmfBytes, payloadOff, payloadLen)
        }
        val msgHash = sha.digest()

        val senderId = senderIdentityResolver(sourceHash)
        val sigValid = if (senderId != null) {
            if (packedNoStamp != null) {
                Ed25519.verifyParts(senderId.ed25519Public32, signature, destHash, sourceHash, packedNoStamp, msgHash)
            } else {
                Ed25519.verifySliceParts(
                    publicKey32 = senderId.ed25519Public32,
                    signature64 = signature,
                    prefix1 = destHash,
                    prefix2 = sourceHash,
                    sliceBuf = lxmfBytes,
                    sliceOff = payloadOff,
                    sliceLen = payloadLen,
                    suffix = msgHash,
                )
            }
        } else {
            false
        }

        return LxmfMessage(
            destinationHash = destHash,
            sourceHash = sourceHash,
            timestampSeconds = timestamp,
            title = String(titleBytes, Charsets.UTF_8),
            content = String(contentBytes, Charsets.UTF_8),
            fields = normalizedFields,
            signature = signature,
            stamp = stamp,
            messageHash = msgHash,
            signatureValid = sigValid,
        )
    }

    data class PackedLxmf(
        val messageHash: ByteArray,
        val signature: ByteArray,
        val fullBytes: ByteArray,
    ) {
        val opportunisticSize: Int get() = (fullBytes.size - 16).coerceAtLeast(0)
        val opportunisticBytes: ByteArray get() = fullBytes.copyOfRange(16, fullBytes.size)
    }
}
