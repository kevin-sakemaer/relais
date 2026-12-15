package fr.sakemaer.relais.features.messaging.domain

enum class ForwardAudioWireMode {
    OPUS_VOICE_NOTE,
    FILE_ATTACHMENT,
}

enum class ForwardImageWireMode {
    LXMF_IMAGE,
    FILE_ATTACHMENT,
}

data class ForwardTarget(
    val conversationId: String,
    val isGroup: Boolean,
    val displayName: String,
    val subtitle: String = "",
)

/**
 * Pure domain policy for multi-target LXMF message forwarding, wire routing, and metadata sanitization.
 */
object MessageForwardPolicy {

    const val MAX_LXMF_IMAGE_FIELD_BYTES = 8L * 1024L * 1024L

    private val HEX_32 = Regex("^[0-9a-f]{32}$")
    private val HEX_128 = Regex("^[0-9a-f]{128}$")

    fun canForward(
        kind: String,
        body: String,
        attachmentPath: String,
        metadataJson: String,
    ): Boolean = when (kind.trim().uppercase()) {
        "TEXT" -> body.isNotBlank()
        "IMAGE", "VIDEO", "AUDIO", "FILE" -> attachmentPath.isNotBlank()
        "LOCATION" -> sanitizeLocationMetadataForForward(metadataJson) != null
        "CONTACT_CARD" -> sanitizeContactCardMetadataForForward(metadataJson) != null
        else -> false
    }

    fun resolveAudioWireMode(
        mimeType: String,
        fileName: String,
        isOggOpus: Boolean,
    ): ForwardAudioWireMode {
        if (isOggOpus) return ForwardAudioWireMode.OPUS_VOICE_NOTE
        val ext = fileName.trim().lowercase().substringAfterLast('.', "")
        val mime = mimeType.trim().lowercase()
        return if (ext == "opus" || mime == "audio/opus") {
            ForwardAudioWireMode.OPUS_VOICE_NOTE
        } else {
            ForwardAudioWireMode.FILE_ATTACHMENT
        }
    }

    fun resolveImageWireMode(sizeBytes: Long): ForwardImageWireMode =
        if (sizeBytes in 1L..MAX_LXMF_IMAGE_FIELD_BYTES) {
            ForwardImageWireMode.LXMF_IMAGE
        } else {
            ForwardImageWireMode.FILE_ATTACHMENT
        }

    fun sanitizeLocationMetadataForForward(metadataJson: String): String? {
        if (metadataJson.isBlank()) return null
        val lat = extractJsonDouble(metadataJson, "lat") ?: return null
        val lon = extractJsonDouble(metadataJson, "lon") ?: return null
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val alt = extractJsonDouble(metadataJson, "alt")?.takeIf { it.isFinite() } ?: 0.0
        val acc = extractJsonDouble(metadataJson, "acc")?.takeIf { it.isFinite() } ?: 0.0
        val ts = extractJsonLong(metadataJson, "ts") ?: 0L
        val batt = extractJsonLong(metadataJson, "batt")?.toInt()?.takeIf { it in 0..100 }
        val chg = extractJsonBoolean(metadataJson, "chg")
        return buildString {
            append("""{"lat":$lat,"lon":$lon,"alt":$alt,"acc":$acc,"ts":$ts,"live":false""")
            if (batt != null) append(""","batt":$batt""")
            if (chg != null) append(""","chg":$chg""")
            append('}')
        }
    }

    fun sanitizeContactCardMetadataForForward(metadataJson: String): String? {
        if (metadataJson.isBlank()) return null
        val rawDest = extractJsonString(metadataJson, "dest")
            ?: extractJsonString(metadataJson, "destHash")
            ?: return null
        val dest = rawDest.trim().lowercase()
        if (!HEX_32.matches(dest)) return null
        val name = (extractJsonString(metadataJson, "name") ?: extractJsonString(metadataJson, "displayName")).orEmpty()
        val rawPk = (extractJsonString(metadataJson, "pk") ?: extractJsonString(metadataJson, "publicKeyHex")).orEmpty()
            .trim()
            .lowercase()
        val pk = if (HEX_128.matches(rawPk)) rawPk else ""
        val note = extractJsonString(metadataJson, "note").orEmpty()
        return """{"dest":"$dest","name":"${escapeJson(name)}","pk":"$pk","note":"${escapeJson(note)}"}"""
    }

    fun filterEligibleTargets(targets: List<ForwardTarget>, query: String): List<ForwardTarget> {
        val cleanQuery = query.trim().lowercase()
        val seen = LinkedHashSet<String>()
        val out = ArrayList<ForwardTarget>()
        for (target in targets) {
            val cleanId = target.conversationId.trim().lowercase()
            if (cleanId.isEmpty() || !seen.add(cleanId)) continue
            if (cleanQuery.isEmpty() ||
                target.displayName.lowercase().contains(cleanQuery) ||
                target.subtitle.lowercase().contains(cleanQuery) ||
                cleanId.contains(cleanQuery)
            ) {
                out.add(target.copy(conversationId = cleanId))
            }
        }
        return out
    }

    private fun extractJsonDouble(json: String, key: String): Double? =
        Regex(""""$key"\s*:\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""").find(json)?.groupValues?.get(1)?.toDoubleOrNull()

    private fun extractJsonLong(json: String, key: String): Long? =
        Regex(""""$key"\s*:\s*(-?\d+)""").find(json)?.groupValues?.get(1)?.toLongOrNull()

    private fun extractJsonBoolean(json: String, key: String): Boolean? =
        Regex(""""$key"\s*:\s*(true|false)""").find(json)?.groupValues?.get(1)?.toBooleanStrictOrNull()

    private fun extractJsonString(json: String, key: String): String? {
        val m = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json) ?: return null
        val raw = m.groupValues[1]
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    '\\', '"', '/' -> sb.append(next)
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    else -> sb.append(next)
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun escapeJson(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
}
