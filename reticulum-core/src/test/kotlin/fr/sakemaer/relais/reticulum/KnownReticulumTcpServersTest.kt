package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.interfaces.KnownReticulumTcpServers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnownReticulumTcpServersTest {

    @Test
    fun catalogHas13ValidUniqueEntries() {
        val all = KnownReticulumTcpServers.all
        assertEquals(13, all.size)

        val ids = all.map { it.id }.toSet()
        assertEquals(all.size, ids.size)

        val endpoints = all.map { KnownReticulumTcpServers.normalizedEndpointKey(it.host, it.port) }.toSet()
        assertEquals(all.size, endpoints.size)

        for (server in all) {
            assertTrue("Invalid host for ${server.id}", KnownReticulumTcpServers.isValidHost(server.host))
            assertTrue("Invalid port for ${server.id}", server.port in 1..65535)
            assertTrue("Blank name for ${server.id}", server.name.isNotBlank())
            assertTrue("Blank region for ${server.id}", server.region.isNotBlank())
        }
    }

    @Test
    fun defaultSeededServersHaveExpectedIdsAndDualEnabledDefaults() {
        val defaults = KnownReticulumTcpServers.defaultSeededServers()
        assertEquals(
            setOf("tcp_preset_sideband", "tcp_preset_rmap", "tcp_preset_nodns1"),
            defaults.map { it.id }.toSet(),
        )
        assertEquals(2, defaults.count { it.defaultEnabled })
        assertTrue(defaults.first { it.id == "tcp_preset_sideband" }.defaultEnabled)
        assertFalse(defaults.first { it.id == "tcp_preset_rmap" }.defaultEnabled)
        assertTrue(defaults.first { it.id == "tcp_preset_nodns1" }.defaultEnabled)
    }

    @Test
    fun findMatchingMatchesCaseAndWhitespaceInsensitive() {
        val matched = KnownReticulumTcpServers.findMatching("  SIDEBAND.CONNECT.RETICULUM.NETWORK ", 7822)
        assertNotNull(matched)
        assertEquals("tcp_preset_sideband", matched?.id)

        assertNull(KnownReticulumTcpServers.findMatching("sideband.connect.reticulum.network", 4242))
        assertNull(KnownReticulumTcpServers.findMatching("unknown.invalid", 4242))
    }

    @Test
    fun parseCustomPortAndHostValidationEdgeCases() {
        assertEquals(1, KnownReticulumTcpServers.parseCustomPort("1"))
        assertEquals(65535, KnownReticulumTcpServers.parseCustomPort(" 65535 "))
        assertNull(KnownReticulumTcpServers.parseCustomPort("0"))
        assertNull(KnownReticulumTcpServers.parseCustomPort("65536"))
        assertNull(KnownReticulumTcpServers.parseCustomPort("-1"))
        assertNull(KnownReticulumTcpServers.parseCustomPort("abc"))
        assertNull(KnownReticulumTcpServers.parseCustomPort(""))

        assertTrue(KnownReticulumTcpServers.isValidHost("rns.example.org"))
        assertTrue(KnownReticulumTcpServers.isValidHost(" 202.61.243.41 "))
        assertFalse(KnownReticulumTcpServers.isValidHost(""))
        assertFalse(KnownReticulumTcpServers.isValidHost("   "))
        assertFalse(KnownReticulumTcpServers.isValidHost("host with space"))
    }
}
