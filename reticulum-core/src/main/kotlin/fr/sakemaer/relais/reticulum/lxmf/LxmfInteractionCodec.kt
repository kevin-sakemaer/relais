package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives

/**
 * Interoperable LXMF reply and tap-back reaction field codec:
 * - Replies: canonical `FIELD_REPLY_TO (0x30)` = 32B target `LXMessage.hash`,
 *   `FIELD_REPLY_QUOTE (0x31)` = UTF-8 quoted snippet, with inbound fallback for
 *   legacy `FIELD_APP_EXTENSIONS_LEGACY (0x10) = {"reply_to": "<hex>"}`.
 * - Reactions: canonical `FIELD_REACTION (0x40) = {REACTION_TO (0x00): bytes(32), REACTION_CONTENT (0x01): utf8}`,
 *   with inbound fallback for legacy `FIELD_APP_EXTENSIONS_LEGACY (0x10) = {"reaction_to": "<hex>", "emoji": "..."}`.
 */
object LxmfInteractionCodec {

    const val MAX_REPLY_QUOTE_CHARS = 240
    const val MAX_REACTION_EMOJI_CHARS = 16

    data class DecodedReply(
        val replyToHashHex: String,
        val replyQuote: String = "",
    )

    data class DecodedReaction(
        val targetHashHex: String,
        val emoji: String,
        val isRemoval: Boolean = false,
    )

    data class DecodedComment(
        val targetMessageHashHex: String,
    )

    data class DecodedContinuation(
        val parentMessageHashHex: String,
    )

    fun decodeComment(fields: Map<Int, Any?>): DecodedComment? {
        val rawMap = fields[LxmfConstants.FIELD_COMMENT] as? Map<*, *> ?: return null
        val rawHash = lookupIntKey(rawMap, LxmfConstants.COMMENT_FOR) ?: lookupStringKey(rawMap, "for")
        val targetHex = extractHashHex(rawHash) ?: return null
        return DecodedComment(targetMessageHashHex = targetHex)
    }

    fun decodeContinuation(fields: Map<Int, Any?>): DecodedContinuation? {
        val rawMap = fields[LxmfConstants.FIELD_CONTINUATION] as? Map<*, *> ?: return null
        val rawHash = lookupIntKey(rawMap, LxmfConstants.CONTINUATION_OF) ?: lookupStringKey(rawMap, "of")
        val parentHex = extractHashHex(rawHash) ?: return null
        return DecodedContinuation(parentMessageHashHex = parentHex)
    }

    fun encodeReplyFields(
        replyToHashHex: String,
        replyQuote: String = "",
    ): Map<Int, Any?> {
        val cleanHash = normalizeHash64(replyToHashHex) ?: return emptyMap()
        val out = LinkedHashMap<Int, Any?>()
        out[LxmfConstants.FIELD_REPLY_TO] = RelaisCryptoPrimitives.hexToBytes(cleanHash)
        val trimmedQuote = replyQuote.trim().take(MAX_REPLY_QUOTE_CHARS)
        if (trimmedQuote.isNotEmpty()) {
            out[LxmfConstants.FIELD_REPLY_QUOTE] = trimmedQuote.toByteArray(Charsets.UTF_8)
        }
        return out
    }

    fun decodeReply(fields: Map<Int, Any?>): DecodedReply? {
        val canonicalHash = extractHashHex(fields[LxmfConstants.FIELD_REPLY_TO])
        if (canonicalHash != null) {
            val quote = extractUtf8(fields[LxmfConstants.FIELD_REPLY_QUOTE])
                ?.trim()
                ?.take(MAX_REPLY_QUOTE_CHARS)
                .orEmpty()
            return DecodedReply(replyToHashHex = canonicalHash, replyQuote = quote)
        }

        val legacyMap = fields[LxmfConstants.FIELD_APP_EXTENSIONS_LEGACY] as? Map<*, *> ?: return null
        val legacyHash = extractHashHex(lookupStringKey(legacyMap, "reply_to")) ?: return null
        return DecodedReply(replyToHashHex = legacyHash, replyQuote = "")
    }

    fun encodeReactionFields(
        targetHashHex: String,
        emoji: String,
        remove: Boolean = false,
    ): Map<Int, Any?> {
        val cleanTarget = normalizeHash64(targetHashHex) ?: return emptyMap()
        val cleanEmoji = emoji.trim().take(MAX_REACTION_EMOJI_CHARS)
        if (cleanEmoji.isEmpty()) return emptyMap()

        val inner = LinkedHashMap<Int, Any?>(2)
        inner[LxmfConstants.REACTION_TO] = RelaisCryptoPrimitives.hexToBytes(cleanTarget)
        inner[LxmfConstants.REACTION_CONTENT] = cleanEmoji.toByteArray(Charsets.UTF_8)
        val fieldKey = if (remove) LxmfConstants.FIELD_REACTION_REMOVE else LxmfConstants.FIELD_REACTION
        return mapOf(fieldKey to inner)
    }

    fun decodeReaction(fields: Map<Int, Any?>): DecodedReaction? {
        val removalMap = fields[LxmfConstants.FIELD_REACTION_REMOVE] as? Map<*, *>
        if (removalMap != null) {
            decodeReactionMap(removalMap, forceRemoval = true)?.let { return it }
        }

        val canonicalMap = fields[LxmfConstants.FIELD_REACTION] as? Map<*, *>
        if (canonicalMap != null) {
            val rawAction = lookupIntKey(canonicalMap, LxmfConstants.REACTION_ACTION)
                ?: lookupStringKey(canonicalMap, "action")
            val isRemovalAction = (rawAction as? Number)?.toInt() == LxmfConstants.REACTION_ACTION_REMOVE ||
                extractUtf8(rawAction)?.trim()?.equals("remove", ignoreCase = true) == true
            decodeReactionMap(canonicalMap, forceRemoval = isRemovalAction)?.let { return it }
        }

        val legacyMap = fields[LxmfConstants.FIELD_APP_EXTENSIONS_LEGACY] as? Map<*, *> ?: return null
        val legacyTarget = extractHashHex(lookupStringKey(legacyMap, "reaction_to"))
        val legacyEmoji = extractUtf8(lookupStringKey(legacyMap, "emoji"))
            ?.trim()
            ?.take(MAX_REACTION_EMOJI_CHARS)
            .orEmpty()
        if (legacyTarget != null && legacyEmoji.isNotEmpty()) {
            return DecodedReaction(targetHashHex = legacyTarget, emoji = legacyEmoji, isRemoval = false)
        }
        return null
    }

    private fun decodeReactionMap(map: Map<*, *>, forceRemoval: Boolean): DecodedReaction? {
        val rawTarget = lookupIntKey(map, LxmfConstants.REACTION_TO)
            ?: lookupStringKey(map, "reaction_to")
        val rawEmoji = lookupIntKey(map, LxmfConstants.REACTION_CONTENT)
            ?: lookupStringKey(map, "emoji")
        val target = extractHashHex(rawTarget)
        val emoji = extractUtf8(rawEmoji)
            ?.trim()
            ?.take(MAX_REACTION_EMOJI_CHARS)
            .orEmpty()
        return if (target != null && emoji.isNotEmpty()) {
            DecodedReaction(targetHashHex = target, emoji = emoji, isRemoval = forceRemoval)
        } else {
            null
        }
    }

    private fun lookupIntKey(map: Map<*, *>, key: Int): Any? {
        for ((k, v) in map) {
            if ((k as? Number)?.toInt() == key || k?.toString() == key.toString()) {
                return v
            }
        }
        return null
    }

    private fun lookupStringKey(map: Map<*, *>, key: String): Any? {
        for ((k, v) in map) {
            val kStr = when (k) {
                is String -> k
                is ByteArray -> String(k, Charsets.UTF_8)
                else -> k?.toString()
            }
            if (kStr == key) return v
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

    private fun extractUtf8(raw: Any?): String? = when (raw) {
        is ByteArray -> String(raw, Charsets.UTF_8)
        is String -> raw
        else -> null
    }

    private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")
}
