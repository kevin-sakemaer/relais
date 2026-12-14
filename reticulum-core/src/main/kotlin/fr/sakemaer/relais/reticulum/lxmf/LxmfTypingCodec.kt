package fr.sakemaer.relais.reticulum.lxmf

/**
 * Ephemeral LXMF typing indicator field codec (`FIELD_TYPING_INDICATOR = 0x5206`):
 * `{ TYPING_ACTION (0x00): Int (0=STOP, 1=TEXT, 2=VOICE), TYPING_TTL_MS (0x01): Long }`.
 * Sent exclusively as unacknowledged fire-and-forget opportunistic single packets to capable peers
 * over fast links (LAN/TCP), never persisted or relayed via Propagation Nodes.
 */
object LxmfTypingCodec {

    const val DEFAULT_TTL_MS = 6_500L
    const val MIN_TTL_MS = 2_000L
    const val MAX_TTL_MS = 12_000L

    enum class TypingActivity(val wireCode: Int) {
        STOP(LxmfConstants.TYPING_ACTION_STOP),
        TEXT(LxmfConstants.TYPING_ACTION_TEXT),
        VOICE(LxmfConstants.TYPING_ACTION_VOICE);

        companion object {
            fun fromWireCode(code: Int): TypingActivity? = entries.firstOrNull { it.wireCode == code }
        }
    }

    data class DecodedTypingIndicator(
        val activity: TypingActivity,
        val ttlMs: Long,
    )

    fun encodeTypingFields(
        activity: TypingActivity,
        ttlMs: Long = DEFAULT_TTL_MS,
    ): Map<Int, Any?> {
        val inner = LinkedHashMap<Int, Any?>(2)
        inner[LxmfConstants.TYPING_ACTION] = activity.wireCode
        inner[LxmfConstants.TYPING_TTL_MS] = ttlMs.coerceIn(MIN_TTL_MS, MAX_TTL_MS)
        return mapOf(
            LxmfConstants.FIELD_TYPING_INDICATOR to inner,
            LxmfConstants.FIELD_CLIENT_CAPABILITIES to LxmfConstants.CAP_DEFAULT_MASK,
        )
    }

    fun decodeTypingIndicator(fields: Map<Int, Any?>): DecodedTypingIndicator? {
        val rawMap = fields[LxmfConstants.FIELD_TYPING_INDICATOR] as? Map<*, *> ?: return null
        val actionCode = (lookupIntKey(rawMap, LxmfConstants.TYPING_ACTION) as? Number)?.toInt() ?: return null
        val activity = TypingActivity.fromWireCode(actionCode) ?: return null
        val rawTtl = (lookupIntKey(rawMap, LxmfConstants.TYPING_TTL_MS) as? Number)?.toLong() ?: DEFAULT_TTL_MS
        return DecodedTypingIndicator(
            activity = activity,
            ttlMs = rawTtl.coerceIn(MIN_TTL_MS, MAX_TTL_MS),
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
}
