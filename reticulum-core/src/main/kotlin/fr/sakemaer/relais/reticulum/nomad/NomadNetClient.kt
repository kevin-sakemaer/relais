package fr.sakemaer.relais.reticulum.nomad

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport

/**
 * NomadNet `.mu` page client over `RnsLink.request(path, fieldData)`.
 * Supports `nomadnetwork.node` destinations and standard `<32-hex>:/page/index.mu` URLs.
 */
class NomadNetClient(
    private val transport: RnsTransport,
) {
    data class NomadAddress(
        val nodeHashHex: String,
        val path: String,
    )

    data class FetchResult(
        val ok: Boolean,
        val nodeHashHex: String,
        val path: String,
        val markup: String = "",
        val error: String? = null,
    )

    suspend fun fetchPage(
        nodeHashHex: String,
        path: String = DEFAULT_INDEX_PATH,
        formData: Map<String, String> = emptyMap(),
        timeoutMs: Long = 20_000L,
    ): FetchResult {
        val cleanNode = LxmaUriCodec.normalizeDestHashHex(nodeHashHex)
            ?: return FetchResult(false, nodeHashHex, path, error = "Invalid NomadNet destination hash")
        val cleanPath = normalizePagePath(path)
        val destBytes = RelaisCryptoPrimitives.hexToBytes(cleanNode)
        val nodeIdentity = transport.pathTable.recallIdentity(destBytes)
        if (nodeIdentity == null) {
            transport.requestPath(destBytes)
        }
        val link = RnsLink.createOutbound(transport, destBytes, nodeIdentity)
        return try {
            if (!link.establish(timeoutMs = 12_000L)) {
                return FetchResult(false, cleanNode, cleanPath, error = "Unable to connect to NomadNet node")
            }
            val payload = if (formData.isEmpty()) null else formData
            val resp = link.request(cleanPath, payload, timeoutMs = timeoutMs)
            val text = when (resp) {
                is ByteArray -> resp.toString(Charsets.UTF_8)
                is String -> resp
                null -> return FetchResult(false, cleanNode, cleanPath, error = "Request timed out")
                else -> resp.toString()
            }
            FetchResult(true, cleanNode, cleanPath, markup = text)
        } finally {
            link.close()
        }
    }

    companion object {
        const val APP_NAME = "nomadnetwork"
        const val ASPECT_NODE = "node"
        const val DEFAULT_INDEX_PATH = "/page/index.mu"

        fun parseAddress(raw: String, currentNodeHex: String = ""): NomadAddress? {
            val trimmed = raw.trim().removePrefix("nomad://")
            if (trimmed.isEmpty()) return null
            if (trimmed.contains(":/")) {
                val nodePart = trimmed.substringBefore(":/")
                val pathPart = "/" + trimmed.substringAfter(":/")
                val node = LxmaUriCodec.normalizeDestHashHex(nodePart) ?: return null
                return NomadAddress(node, normalizePagePath(pathPart))
            }
            val maybeHash = LxmaUriCodec.normalizeDestHashHex(trimmed)
            if (maybeHash != null) {
                return NomadAddress(maybeHash, DEFAULT_INDEX_PATH)
            }
            val curNode = LxmaUriCodec.normalizeDestHashHex(currentNodeHex) ?: return null
            return NomadAddress(curNode, normalizePagePath(trimmed))
        }

        fun normalizePagePath(raw: String): String {
            val clean = raw.trim().ifBlank { DEFAULT_INDEX_PATH }
            return if (clean.startsWith("/")) clean else "/$clean"
        }
    }
}
