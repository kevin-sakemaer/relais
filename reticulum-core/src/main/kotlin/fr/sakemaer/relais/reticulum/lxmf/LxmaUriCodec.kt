package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsDestination

/**
 * Parser & formatter for `lxma://` URIs / QR codes and LXMF Announce `app_data`.
 */
object LxmaUriCodec {

    private val HEX_32 = Regex("^[0-9a-fA-F]{32}$")
    private val HEX_128 = Regex("^[0-9a-fA-F]{128}$")

    data class ParsedLxmaUri(
        val destHashHex: String,
        val displayName: String? = null,
        val publicKeyHex: String? = null,
    )

    const val SF_COMPRESSION = 0x00
    const val PN_META_VERSION = 0x00
    const val PN_META_NAME = 0x01
    const val PN_META_IMPL_NAME = 0xFE

    data class AnnounceMetadata(
        val displayName: String,
        val stampCost: Int?,
        val stampCostExact: Double? = stampCost?.toDouble(),
        val compressionSupported: Boolean = false,
    )

    data class PropagationNodeMetadata(
        val displayName: String,
        val active: Boolean = true,
        val stampCost: Int? = null,
        val perTransferLimitKb: Int? = null,
        val stampCostExact: Double? = null,
        val stampCostFlexibility: Double? = null,
        val implName: String? = null,
        val version: String? = null,
        val isSpec132Valid: Boolean = false,
    )

    fun isPublicKeyMatchingLxmfDest(publicKeyHex: String?, destHashHex: String?): Boolean {
        val cleanDest = normalizeDestHashHex(destHashHex) ?: return false
        val cleanPk = normalizePublicKeyHex(publicKeyHex) ?: return false
        return runCatching {
            val pkBytes = RelaisCryptoPrimitives.hexToBytes(cleanPk)
            val id = RnsIdentity.fromPublicKey(pkBytes)
            val derived = RelaisCryptoPrimitives.toHexLower(
                RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY),
            )
            derived == cleanDest
        }.getOrDefault(false)
    }

    fun normalizePublicKeyHex(raw: String?): String? {
        val clean = raw?.trim()?.replace(" ", "")?.lowercase() ?: return null
        return if (HEX_128.matches(clean)) clean else null
    }

    fun formatUri(
        destHashHex: String,
        displayName: String? = null,
        publicKeyHex: String? = null,
    ): String {
        val clean = normalizeDestHashHex(destHashHex)
            ?: throw IllegalArgumentException("Invalid 32-hex LXMF destination hash")
        val params = ArrayList<String>(2)
        if (!displayName.isNullOrBlank()) {
            val encodedName = java.net.URLEncoder.encode(displayName.trim(), Charsets.UTF_8.name())
            params.add("name=$encodedName")
        }
        val cleanPk = normalizePublicKeyHex(publicKeyHex)
        if (cleanPk != null && isPublicKeyMatchingLxmfDest(cleanPk, clean)) {
            params.add("pk=$cleanPk")
        }
        return if (params.isEmpty()) {
            "lxma://$clean"
        } else {
            "lxma://$clean?${params.joinToString("&")}"
        }
    }

    fun parseUriOrHex(raw: String?): ParsedLxmaUri? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        val withoutScheme = when {
            s.startsWith("lxma://", ignoreCase = true) -> s.substring(7)
            s.startsWith("lxmf://", ignoreCase = true) -> s.substring(7)
            else -> s
        }
        val qIdx = withoutScheme.indexOf('?')
        val hashPart = (if (qIdx >= 0) withoutScheme.substring(0, qIdx) else withoutScheme)
            .trim()
            .removePrefix("<")
            .removeSuffix(">")
        val cleanHex = normalizeDestHashHex(hashPart) ?: return null
        var name: String? = null
        var verifiedPk: String? = null
        if (qIdx >= 0 && qIdx + 1 < withoutScheme.length) {
            val query = withoutScheme.substring(qIdx + 1)
            for (param in query.split('&')) {
                val eq = param.indexOf('=')
                if (eq > 0) {
                    val key = param.substring(0, eq)
                    val valRaw = param.substring(eq + 1)
                    if (key.equals("name", ignoreCase = true)) {
                        name = runCatching {
                            java.net.URLDecoder.decode(valRaw, Charsets.UTF_8.name())
                        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                    } else if (key.equals("pk", ignoreCase = true)) {
                        val candidate = normalizePublicKeyHex(valRaw)
                        if (candidate != null && isPublicKeyMatchingLxmfDest(candidate, cleanHex)) {
                            verifiedPk = candidate
                        }
                    }
                }
            }
        }
        return ParsedLxmaUri(destHashHex = cleanHex, displayName = name, publicKeyHex = verifiedPk)
    }

    fun normalizeDestHashHex(raw: String?): String? {
        val clean = raw?.trim()?.replace(" ", "")?.lowercase() ?: return null
        return if (HEX_32.matches(clean)) clean else null
    }

    fun encodeAnnounceAppData(displayName: String, stampCost: Int? = null): ByteArray {
        val nameBytes = displayName.trim().toByteArray(Charsets.UTF_8)
        return MinimalMsgPack.pack(listOf<Any?>(nameBytes, stampCost))
    }

    fun decodeAnnounceAppData(appData: ByteArray?): AnnounceMetadata {
        if (appData == null || appData.isEmpty()) {
            return AnnounceMetadata(displayName = "", stampCost = null)
        }
        val unpacked = runCatching { MinimalMsgPack.unpack(appData) }.getOrNull()
        if (unpacked is List<*> && unpacked.isNotEmpty()) {
            val nameRaw = unpacked[0]
            val name = when (nameRaw) {
                is ByteArray -> String(nameRaw, Charsets.UTF_8).trim()
                is String -> nameRaw.trim()
                else -> ""
            }
            val costInt = (unpacked.getOrNull(1) as? Number)?.toInt()
            val peerFlags = unpacked.getOrNull(2)
            val compressionSupported = when (peerFlags) {
                is Number -> (peerFlags.toInt() and (1 shl SF_COMPRESSION)) != 0 || peerFlags.toInt() != 0
                is Boolean -> peerFlags
                is List<*> -> peerFlags.any { (it as? Number)?.toInt() == SF_COMPRESSION }
                else -> false
            }
            val fractional = (unpacked.getOrNull(3) as? Number)?.toDouble()
            val costExact = fractional ?: costInt?.toDouble()
            val effectiveInt = costInt ?: fractional?.let { kotlin.math.ceil(it).toInt() }
            return AnnounceMetadata(
                displayName = name,
                stampCost = effectiveInt,
                stampCostExact = costExact,
                compressionSupported = compressionSupported,
            )
        }
        // Legacy UTF-8 display name fallback
        val legacy = String(appData, Charsets.UTF_8).trim()
            .filter { !it.isISOControl() }
        return AnnounceMetadata(displayName = legacy, stampCost = null)
    }

    /**
     * Parses `lxmf.propagation` announce `app_data` per `LXMF 1.3.2` (`PN_META_*`).
     * Supports `[legacy, timebase, node_state, transfer_limit, sync_limit, stamp_cost, metadata_dict, ...]`
     * and validates `pn_announce_data_is_valid` metadata (`PN_META_IMPL_NAME = 0xFE`, `PN_META_VERSION = 0x00`).
     */
    fun decodePropagationAnnounceAppData(appData: ByteArray?): PropagationNodeMetadata {
        if (appData == null || appData.isEmpty()) {
            return PropagationNodeMetadata(displayName = "")
        }
        val unpacked = runCatching { MinimalMsgPack.unpack(appData) }.getOrNull()
        if (unpacked is List<*> && unpacked.size >= 3 && (unpacked[0] is Boolean || unpacked[2] is Boolean)) {
            val active = (unpacked.getOrNull(2) as? Boolean) ?: true
            val transferLimit = (unpacked.getOrNull(3) as? Number)?.toInt()
            val rawStampCost = unpacked.getOrNull(5)
            val stampCost = when (rawStampCost) {
                is Number -> rawStampCost.toInt()
                is List<*> -> (rawStampCost.getOrNull(0) as? Number)?.toInt()
                else -> null
            }
            val rawFractionalCosts = unpacked.getOrNull(7) as? List<*>
            val stampCostExact = (rawFractionalCosts?.getOrNull(0) as? Number)?.toDouble()
                ?: (rawStampCost as? Number)?.toDouble()
                ?: ((rawStampCost as? List<*>)?.getOrNull(0) as? Number)?.toDouble()
            val stampCostFlexibility = (rawFractionalCosts?.getOrNull(1) as? Number)?.toDouble()
                ?: ((rawStampCost as? List<*>)?.getOrNull(1) as? Number)?.toDouble()
            val metaMap = unpacked.getOrNull(6) as? Map<*, *>
            val name = decodeMetaText(lookupMetaValue(metaMap, PN_META_NAME))
            val implName = decodeMetaText(lookupMetaValue(metaMap, PN_META_IMPL_NAME)).ifBlank { null }
            val version = decodeMetaText(lookupMetaValue(metaMap, PN_META_VERSION)).ifBlank { null }
            val isSpecValid = isPnAnnounceSpec132Valid(unpacked, metaMap)
            return PropagationNodeMetadata(
                displayName = name,
                active = active,
                stampCost = stampCost,
                perTransferLimitKb = transferLimit,
                stampCostExact = stampCostExact,
                stampCostFlexibility = stampCostFlexibility,
                implName = implName,
                version = version,
                isSpec132Valid = isSpecValid,
            )
        }
        val fallback = decodeAnnounceAppData(appData)
        return PropagationNodeMetadata(
            displayName = fallback.displayName,
            stampCost = fallback.stampCost,
            stampCostExact = fallback.stampCostExact,
        )
    }

    private fun lookupMetaValue(metaMap: Map<*, *>?, key: Int): Any? =
        metaMap?.entries?.firstOrNull { (k, _) ->
            (k as? Number)?.toInt() == key || k?.toString() == key.toString()
        }?.value

    private fun decodeMetaText(raw: Any?): String = when (raw) {
        is ByteArray -> String(raw, Charsets.UTF_8).trim()
        is String -> raw.trim()
        else -> ""
    }

    private fun isPnAnnounceSpec132Valid(data: List<*>, metaMap: Map<*, *>?): Boolean {
        if (data.size < 7 || metaMap == null) return false
        if (data[1] !is Number || data[2] !is Boolean || data[3] !is Number || data[4] !is Number) return false
        val stampCosts = data[5] as? List<*> ?: return false
        if (stampCosts.size < 3 || stampCosts.take(3).any { it !is Number }) return false
        if (lookupMetaValue(metaMap, PN_META_IMPL_NAME) == null || lookupMetaValue(metaMap, PN_META_VERSION) == null) return false
        val frac = data.getOrNull(7) ?: return true
        return frac is List<*> && frac.size >= 3 && frac.take(3).all { it is Number }
    }

    fun formatShortHash(destHashHex: String): String {
        val clean = normalizeDestHashHex(destHashHex) ?: return destHashHex
        return "${clean.take(6)}…${clean.takeLast(6)}"
    }

    fun hexToDestHash16(destHashHex: String): ByteArray {
        val clean = normalizeDestHashHex(destHashHex)
            ?: throw IllegalArgumentException("Invalid 32-hex LXMF hash")
        return RelaisCryptoPrimitives.hexToBytes(clean)
    }
}
