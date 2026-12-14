package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives

/**
 * Interoperable LXMF read-receipt and client-capability advertisement codec:
 * - `FIELD_CLIENT_CAPABILITIES (0x5203)`: integer bitmask (`CAP_READ_RECEIPTS = 1`).
 *   Non-Relais clients (Sideband, MeshChat, etc.) omit `0x5203` and ignore unknown extension keys.
 * - `FIELD_READ_RECEIPT (0x5201)`: MsgPack map
 *   `{ READ_RECEIPT_TARGETS (0x00): List<ByteArray(32)>, READ_RECEIPT_AT_MS (0x01): Long }`.
 */
object LxmfReadReceiptCodec {

    const val MAX_BATCH_HASHES = 6

    data class DecodedReadReceipt(
        val targetMessageHashes: List<String>,
        val readAtMs: Long,
    )

    fun encodeCapabilityFields(
        capabilitiesMask: Int = LxmfConstants.CAP_READ_RECEIPTS,
    ): Map<Int, Any?> = mapOf(LxmfConstants.FIELD_CLIENT_CAPABILITIES to capabilitiesMask)

    fun decodeCapabilitiesMask(fields: Map<Int, Any?>): Int =
        (fields[LxmfConstants.FIELD_CLIENT_CAPABILITIES] as? Number)?.toInt() ?: 0

    fun hasReadReceiptCapability(fields: Map<Int, Any?>): Boolean =
        (decodeCapabilitiesMask(fields) and LxmfConstants.CAP_READ_RECEIPTS) != 0

    fun hasTypingIndicatorCapability(fields: Map<Int, Any?>): Boolean =
        (decodeCapabilitiesMask(fields) and LxmfConstants.CAP_TYPING_INDICATOR) != 0

    fun encodeReadReceiptFields(
        targetHashesHex: List<String>,
        readAtMs: Long,
    ): Map<Int, Any?> {
        val seen = HashSet<String>()
        val encodedTargets = ArrayList<ByteArray>(minOf(targetHashesHex.size, MAX_BATCH_HASHES))
        for (raw in targetHashesHex) {
            if (encodedTargets.size >= MAX_BATCH_HASHES) break
            val clean = normalizeHash64(raw) ?: continue
            if (!seen.add(clean)) continue
            encodedTargets.add(RelaisCryptoPrimitives.hexToBytes(clean))
        }
        if (encodedTargets.isEmpty()) return emptyMap()

        val inner = LinkedHashMap<Int, Any?>(2)
        inner[LxmfConstants.READ_RECEIPT_TARGETS] = encodedTargets
        inner[LxmfConstants.READ_RECEIPT_AT_MS] = readAtMs
        return mapOf(
            LxmfConstants.FIELD_READ_RECEIPT to inner,
            LxmfConstants.FIELD_CLIENT_CAPABILITIES to LxmfConstants.CAP_DEFAULT_MASK,
        )
    }

    fun decodeReadReceipt(fields: Map<Int, Any?>): DecodedReadReceipt? {
        val rawMap = fields[LxmfConstants.FIELD_READ_RECEIPT] as? Map<*, *> ?: return null
        val rawTargets = lookupIntKey(rawMap, LxmfConstants.READ_RECEIPT_TARGETS) as? List<*> ?: return null

        val seen = HashSet<String>()
        val targets = ArrayList<String>()
        for (entry in rawTargets) {
            if (targets.size >= MAX_BATCH_HASHES) break
            val hex = extractHashHex(entry) ?: continue
            if (seen.add(hex)) {
                targets.add(hex)
            }
        }
        if (targets.isEmpty()) return null

        val readAtMs = (lookupIntKey(rawMap, LxmfConstants.READ_RECEIPT_AT_MS) as? Number)?.toLong() ?: 0L
        return DecodedReadReceipt(
            targetMessageHashes = targets,
            readAtMs = readAtMs,
        )
    }

    private fun lookupIntKey(map: Map<*, *>, key: Int): Any? {
        for ((k, v) in map) {
            if ((k as? Number)?.toInt() == key || k?.toString() == key.toString()) {
                return v
            }
        }
        return null
    }

    private fun normalizeHash64(hex: String?): String? {
        val clean = hex?.trim()?.lowercase().orEmpty()
        if (clean.length != 64 || !HEX_64_REGEX.matches(clean)) return null
        return clean
    }

    private fun extractHashHex(raw: Any?): String? = when (raw) {
        is ByteArray -> when (raw.size) {
            32 -> RelaisCryptoPrimitives.toHexLower(raw)
            64 -> normalizeHash64(String(raw, Charsets.UTF_8))
            else -> null
        }
        is String -> normalizeHash64(raw)
        else -> null
    }

    private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")
}
