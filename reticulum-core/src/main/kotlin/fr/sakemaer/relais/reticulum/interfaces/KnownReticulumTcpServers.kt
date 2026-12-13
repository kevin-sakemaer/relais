package fr.sakemaer.relais.reticulum.interfaces

/**
 * Known public community Reticulum TCP hubs verified against live endpoints.
 */
data class KnownTcpServer(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val region: String,
    val note: String,
    val defaultSeeded: Boolean = false,
    val defaultEnabled: Boolean = false,
)

/**
 * Curated directory of known public Reticulum TCPClientInterface hubs and validation helpers.
 */
object KnownReticulumTcpServers {

    val all: List<KnownTcpServer> = listOf(
        KnownTcpServer(
            id = "tcp_preset_sideband",
            name = "Sideband Hub",
            host = "sideband.connect.reticulum.network",
            port = 7822,
            region = "GLOBAL",
            note = "Public Sideband / Reticulum hub",
            defaultSeeded = true,
            defaultEnabled = true,
        ),
        KnownTcpServer(
            id = "tcp_preset_rmap",
            name = "rmap.world",
            host = "rmap.world",
            port = 4242,
            region = "EU",
            note = "Public RMAP World backbone",
            defaultSeeded = true,
            defaultEnabled = false,
        ),
        KnownTcpServer(
            id = "tcp_preset_nodns1",
            name = "noDNS1 (Direct IP)",
            host = "202.61.243.41",
            port = 4965,
            region = "EU",
            note = "Direct IP hub without DNS",
            defaultSeeded = true,
            defaultEnabled = true,
        ),
        KnownTcpServer(
            id = "tcp_preset_nodns2",
            name = "noDNS2 (Direct IP)",
            host = "193.26.158.230",
            port = 4965,
            region = "EU",
            note = "Secondary direct IP hub without DNS",
        ),
        KnownTcpServer(
            id = "tcp_preset_bnz",
            name = "RNS bnZ-NODE01",
            host = "node01.rns.bnz.se",
            port = 4242,
            region = "EU-SE",
            note = "Community hub (Sweden)",
        ),
        KnownTcpServer(
            id = "tcp_preset_sofia",
            name = "RNS Sofia",
            host = "193.193.182.147",
            port = 4242,
            region = "EU-BG",
            note = "Community hub (Bulgaria, direct IP)",
        ),
        KnownTcpServer(
            id = "tcp_preset_sparknode",
            name = "SparkN0de",
            host = "aspark.uber.space",
            port = 44860,
            region = "EU-DE",
            note = "Community hub (Germany)",
        ),
        KnownTcpServer(
            id = "tcp_preset_rnet",
            name = "R-Net TCP",
            host = "istanbul.reserve.network",
            port = 9034,
            region = "EU-TR",
            note = "Community hub (Istanbul)",
        ),
        KnownTcpServer(
            id = "tcp_preset_kin",
            name = "rns.kin.earth",
            host = "rns.kin.earth",
            port = 4242,
            region = "GLOBAL",
            note = "Kin Earth community hub",
        ),
        KnownTcpServer(
            id = "tcp_preset_beleth",
            name = "Beleth RNS Hub",
            host = "rns.beleth.net",
            port = 4242,
            region = "US",
            note = "Beleth community hub",
        ),
        KnownTcpServer(
            id = "tcp_preset_jlamothe",
            name = "Jon's Node",
            host = "rns.jlamothe.net",
            port = 4242,
            region = "NA",
            note = "North America community hub",
        ),
        KnownTcpServer(
            id = "tcp_preset_us_east",
            name = "RNS Transport US-East",
            host = "45.77.109.86",
            port = 4965,
            region = "US-E",
            note = "US-East hub (direct IP)",
        ),
        KnownTcpServer(
            id = "tcp_preset_g00n",
            name = "g00n.cloud Hub",
            host = "dfw.us.g00n.cloud",
            port = 6969,
            region = "US-TX",
            note = "Dallas community hub",
        ),
    )

    fun defaultSeededServers(): List<KnownTcpServer> = all.filter { it.defaultSeeded }

    fun normalizedEndpointKey(host: String, port: Int): String = "${host.trim().lowercase()}:$port"

    fun findMatching(host: String, port: Int): KnownTcpServer? {
        val key = normalizedEndpointKey(host, port)
        return all.firstOrNull { normalizedEndpointKey(it.host, it.port) == key }
    }

    fun parseCustomPort(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf { it in 1..65535 }

    fun isValidHost(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.isNotEmpty() && trimmed.length <= 253 && trimmed.none { it.isWhitespace() }
    }
}
