package fr.sakemaer.relais.reticulum.interfaces

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Pure-Kotlin RNS `AutoInterface` multicast address derivation & discovery token codec.
 */
object AutoInterfaceCodec {

    const val DEFAULT_GROUP_ID = "reticulum"
    const val DEFAULT_DISCOVERY_PORT = 29716
    const val DEFAULT_UNICAST_DISCOVERY_PORT = DEFAULT_DISCOVERY_PORT + 1
    const val DEFAULT_DATA_PORT = 42671
    const val DEFAULT_IPV4_DISCOVERY_PORT = DEFAULT_DISCOVERY_PORT + 2
    const val DEFAULT_IPV4_DATA_PORT = DEFAULT_DATA_PORT + 1
    const val PEER_TIMEOUT_MS = 22_000L
    const val ANNOUNCE_INTERVAL_MS = 2_000L
    const val FRAME_DEDUP_TTL_MS = 2_000L

    private val ALLOWED_LAN_PREFIXES = listOf("wl", "eth", "en", "ap", "swlan", "usb", "rndis", "ncm", "br")
    private val IGNORED_IFACE_PREFIXES = listOf("lo", "rmnet", "r_rmnet", "ccmni", "tun", "tap", "wg", "dummy", "p2p", "v4-", "ip6tnl", "sit", "gre", "virbr", "docker", "veth", "br-")

    fun isEligibleLanInterfaceName(name: String): Boolean {
        val clean = name.trim().lowercase()
        if (clean.isEmpty()) return false
        if (IGNORED_IFACE_PREFIXES.any { clean.startsWith(it) }) return false
        return ALLOWED_LAN_PREFIXES.any { clean.startsWith(it) }
    }

    fun shouldRebindOnInterfaceChange(
        boundV6Name: String?,
        boundV6Ip: String?,
        curV6Name: String?,
        curV6Ip: String?,
        retryV6OnAppear: Boolean,
        boundV4Name: String?,
        boundV4Ip: String?,
        curV4Name: String?,
        curV4Ip: String?,
        retryV4OnAppear: Boolean,
    ): Boolean {
        if (boundV6Name != null && boundV6Ip != null) {
            if (curV6Name == null || curV6Name != boundV6Name || curV6Ip != boundV6Ip) return true
        } else if (retryV6OnAppear && curV6Name != null) {
            return true
        }
        if (boundV4Name != null && boundV4Ip != null) {
            if (curV4Name == null || curV4Name != boundV4Name || curV4Ip != boundV4Ip) return true
        } else if (retryV4OnAppear && curV4Name != null) {
            return true
        }
        return false
    }

    /**
     * Derives the RNS IPv6 link-local multicast address (`ff12:0:...`) from [groupId].
     */
    fun deriveMulticastGroupAddress(groupId: String = DEFAULT_GROUP_ID): String {
        val g = RelaisCryptoPrimitives.sha256(groupId.toByteArray(Charsets.UTF_8))
        val parts = ArrayList<String>(7)
        parts.add("ff12")
        parts.add("0")
        // RNS AutoInterface takes bytes 2..13 as 6 big-endian 16-bit hex groups
        for (i in 1..6) {
            val word = ((g[i * 2].toInt() and 0xFF) shl 8) or (g[i * 2 + 1].toInt() and 0xFF)
            parts.add(word.toString(16))
        }
        return parts.joinToString(":")
    }

    /**
     * Normalizes an IPv6 address string to canonical RFC 5952 compressed lowercase form without scope `%...`,
     * so uncompressed JVM `fe80:0:0:0:...` produces the same SHA-256 discovery token as Python RNS (`fe80::...`).
     */
    fun normalizeLinkLocalIpv6(raw: String): String {
        val clean = raw.substringBefore('%').trim().lowercase()
        if (clean.isEmpty()) return ""
        val parsed = runCatching { InetAddress.getByName(clean) as? Inet6Address }.getOrNull() ?: return clean
        val bytes = parsed.address
        val hextets = IntArray(8) { idx ->
            ((bytes[idx * 2].toInt() and 0xFF) shl 8) or (bytes[idx * 2 + 1].toInt() and 0xFF)
        }
        var bestStart = -1
        var bestLen = 0
        var curStart = -1
        var curLen = 0
        for (i in 0 until 8) {
            if (hextets[i] == 0) {
                if (curStart == -1) {
                    curStart = i
                    curLen = 1
                } else {
                    curLen++
                }
                if (curLen > bestLen) {
                    bestStart = curStart
                    bestLen = curLen
                }
            } else {
                curStart = -1
                curLen = 0
            }
        }
        if (bestLen < 2) {
            return hextets.joinToString(":") { it.toString(16) }
        }
        val sb = StringBuilder()
        var i = 0
        while (i < 8) {
            if (i == bestStart) {
                sb.append("::")
                i += bestLen
                if (i >= 8) break
            } else {
                if (i > 0 && i != bestStart + bestLen) {
                    sb.append(':')
                }
                sb.append(hextets[i].toString(16))
                i++
            }
        }
        return sb.toString()
    }

    fun computeDiscoveryToken(groupId: String, linkLocalAddressNoScope: String): ByteArray {
        val normalizedIp = normalizeLinkLocalIpv6(linkLocalAddressNoScope)
        val input = groupId.toByteArray(Charsets.UTF_8) + normalizedIp.toByteArray(Charsets.UTF_8)
        return RelaisCryptoPrimitives.sha256(input)
    }

    fun verifyDiscoveryToken(groupId: String, senderLinkLocalIp: String, token: ByteArray): Boolean {
        if (token.size != 32) return false
        val expected = computeDiscoveryToken(groupId, normalizeLinkLocalIpv6(senderLinkLocalIp))
        return RelaisCryptoPrimitives.constantTimeEquals(expected, token)
    }

    fun computeIpv4DiscoveryToken(groupId: String, ipv4Address: String): ByteArray {
        val cleanIp = ipv4Address.trim()
        return RelaisCryptoPrimitives.sha256("rns_v4:$groupId:$cleanIp".toByteArray(Charsets.UTF_8))
    }

    fun verifyIpv4DiscoveryToken(groupId: String, senderIpv4: String, token: ByteArray): Boolean {
        if (token.size != 32) return false
        val expected = computeIpv4DiscoveryToken(groupId, senderIpv4)
        return RelaisCryptoPrimitives.constantTimeEquals(expected, token)
    }
}
