package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives

/**
 * Interoperable LXMF contact card field codec (`FIELD_CONTACT_CARD = 0x5202`).
 * Includes cryptographic validation that any embedded 64-byte public key matches
 * the advertised 16-byte `lxmf.delivery` destination hash.
 */
object LxmfContactCardCodec {

    const val MAX_NAME_CHARS = 64
    const val MAX_NOTE_CHARS = 240
    private val LXMA_INLINE_REGEX = Regex("""lxma://[0-9a-fA-F]{32}(?:\?[^\s]+)?""")

    data class ContactCardPayload(
        val destHashHex: String,
        val displayName: String,
        val publicKeyHex: String? = null,
        val introNote: String = "",
    )

    fun encodeFields(card: ContactCardPayload): Map<Int, Any?> {
        val cleanDest = LxmaUriCodec.normalizeDestHashHex(card.destHashHex) ?: return emptyMap()
        val cleanName = card.displayName.trim().take(MAX_NAME_CHARS).ifBlank { cleanDest.take(8) }
        val inner = LinkedHashMap<Int, Any?>(4)
        inner[LxmfConstants.CONTACT_DEST_HASH] = RelaisCryptoPrimitives.hexToBytes(cleanDest)
        inner[LxmfConstants.CONTACT_NAME] = cleanName.toByteArray(Charsets.UTF_8)

        val cleanPk = LxmaUriCodec.normalizePublicKeyHex(card.publicKeyHex)
        if (cleanPk != null && LxmaUriCodec.isPublicKeyMatchingLxmfDest(cleanPk, cleanDest)) {
            inner[LxmfConstants.CONTACT_PUBLIC_KEY] = RelaisCryptoPrimitives.hexToBytes(cleanPk)
        }

        val cleanNote = card.introNote.trim().take(MAX_NOTE_CHARS)
        if (cleanNote.isNotEmpty()) {
            inner[LxmfConstants.CONTACT_NOTE] = cleanNote.toByteArray(Charsets.UTF_8)
        }
        return mapOf(LxmfConstants.FIELD_CONTACT_CARD to inner)
    }

    fun buildFallbackBody(card: ContactCardPayload): String {
        val cleanDest = LxmaUriCodec.normalizeDestHashHex(card.destHashHex) ?: return card.introNote.trim()
        val cleanName = card.displayName.trim().take(MAX_NAME_CHARS)
        val uri = LxmaUriCodec.formatUri(cleanDest, cleanName.ifBlank { null }, card.publicKeyHex)
        val note = card.introNote.trim().take(MAX_NOTE_CHARS)
        return buildString {
            if (cleanName.isNotEmpty()) append(cleanName).append('\n')
            if (note.isNotEmpty()) append(note).append('\n')
            append(uri)
        }
    }

    fun decode(fields: Map<Int, Any?>, fallbackBody: String = ""): ContactCardPayload? {
        val rawMap = fields[LxmfConstants.FIELD_CONTACT_CARD] as? Map<*, *>
        if (rawMap != null) {
            val destHex = extractDestHashHex(lookupIntKey(rawMap, LxmfConstants.CONTACT_DEST_HASH))
            if (destHex != null) {
                val name = extractUtf8(lookupIntKey(rawMap, LxmfConstants.CONTACT_NAME))
                    ?.trim()
                    ?.take(MAX_NAME_CHARS)
                    ?.ifBlank { destHex.take(8) }
                    ?: destHex.take(8)
                val pkCandidate = extractPublicKeyHex(lookupIntKey(rawMap, LxmfConstants.CONTACT_PUBLIC_KEY))
                val verifiedPk = pkCandidate?.takeIf { LxmaUriCodec.isPublicKeyMatchingLxmfDest(it, destHex) }
                val note = extractUtf8(lookupIntKey(rawMap, LxmfConstants.CONTACT_NOTE))
                    ?.trim()
                    ?.take(MAX_NOTE_CHARS)
                    .orEmpty()
                return ContactCardPayload(
                    destHashHex = destHex,
                    displayName = name,
                    publicKeyHex = verifiedPk,
                    introNote = note,
                )
            }
        }
        return decodeFallbackFromBody(fallbackBody)
    }

    private fun decodeFallbackFromBody(body: String): ContactCardPayload? {
        val match = LXMA_INLINE_REGEX.find(body) ?: return null
        val parsed = LxmaUriCodec.parseUriOrHex(match.value) ?: return null
        return ContactCardPayload(
            destHashHex = parsed.destHashHex,
            displayName = parsed.displayName?.take(MAX_NAME_CHARS) ?: parsed.destHashHex.take(8),
            publicKeyHex = parsed.publicKeyHex,
            introNote = "",
        )
    }

    private fun lookupIntKey(map: Map<*, *>, key: Int): Any? {
        for ((k, v) in map) {
            if ((k as? Number)?.toInt() == key || k?.toString() == key.toString()) return v
        }
        return null
    }

    private fun extractDestHashHex(raw: Any?): String? = when (raw) {
        is ByteArray -> if (raw.size == 16) RelaisCryptoPrimitives.toHexLower(raw) else null
        is String -> LxmaUriCodec.normalizeDestHashHex(raw)
        else -> null
    }

    private fun extractPublicKeyHex(raw: Any?): String? = when (raw) {
        is ByteArray -> if (raw.size == 64) RelaisCryptoPrimitives.toHexLower(raw) else null
        is String -> LxmaUriCodec.normalizePublicKeyHex(raw)
        else -> null
    }

    private fun extractUtf8(raw: Any?): String? = when (raw) {
        is ByteArray -> String(raw, Charsets.UTF_8)
        is String -> raw
        else -> null
    }
}
