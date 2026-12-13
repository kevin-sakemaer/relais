package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LxmaUriPublicKeyTest {

    private fun lxmfDestHex(identity: RnsIdentity): String =
        RelaisCryptoPrimitives.toHexLower(
            RnsDestination.destinationHash(identity, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY),
        )

    @Test
    fun formatAndParseWithValidPublicKeyRoundTrips() {
        val id = RnsIdentity.generate()
        val destHex = lxmfDestHex(id)
        val pkHex = RelaisCryptoPrimitives.toHexLower(id.publicKey)

        val uri = LxmaUriCodec.formatUri(destHex, "Alice", pkHex)
        assertTrue(uri.contains("name=Alice"))
        assertTrue(uri.contains("pk=$pkHex"))

        val parsed = LxmaUriCodec.parseUriOrHex(uri)
        assertNotNull(parsed)
        assertEquals(destHex, parsed.destHashHex)
        assertEquals("Alice", parsed.displayName)
        assertEquals(pkHex, parsed.publicKeyHex)
    }

    @Test
    fun spoofedPublicKeyIsRejectedOnParseAndFormat() {
        val alice = RnsIdentity.generate()
        val eve = RnsIdentity.generate()
        val aliceDest = lxmfDestHex(alice)
        val evePk = RelaisCryptoPrimitives.toHexLower(eve.publicKey)

        assertFalse(LxmaUriCodec.isPublicKeyMatchingLxmfDest(evePk, aliceDest))

        // formatUri ignores mismatched pk
        val safeUri = LxmaUriCodec.formatUri(aliceDest, "Alice", evePk)
        assertFalse(safeUri.contains("pk="))

        // Hand-crafted URI with mismatched pk yields null publicKeyHex
        val crafted = "lxma://$aliceDest?name=Alice&pk=$evePk"
        val parsed = LxmaUriCodec.parseUriOrHex(crafted)
        assertNotNull(parsed)
        assertEquals(aliceDest, parsed.destHashHex)
        assertEquals("Alice", parsed.displayName)
        assertNull(parsed.publicKeyHex)
    }

    @Test
    fun legacyUriWithoutPublicKeyRemainsSupported() {
        val id = RnsIdentity.generate()
        val destHex = lxmfDestHex(id)
        val parsed = LxmaUriCodec.parseUriOrHex("lxma://$destHex?name=Bob")
        assertNotNull(parsed)
        assertEquals(destHex, parsed.destHashHex)
        assertEquals("Bob", parsed.displayName)
        assertNull(parsed.publicKeyHex)
    }
}
