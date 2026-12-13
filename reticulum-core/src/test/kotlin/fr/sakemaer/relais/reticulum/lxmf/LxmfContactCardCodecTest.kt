package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LxmfContactCardCodecTest {

    private fun lxmfDestBytes(identity: RnsIdentity): ByteArray =
        RnsDestination.destinationHash(identity, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

    @Test
    fun contactCardRoundTripsThroughLxmfCodec() {
        val sender = RnsIdentity.generate()
        val recipient = RnsIdentity.generate()
        val shared = RnsIdentity.generate()
        val sharedDestHex = RelaisCryptoPrimitives.toHexLower(lxmfDestBytes(shared))
        val sharedPkHex = RelaisCryptoPrimitives.toHexLower(shared.publicKey)

        val card = LxmfContactCardCodec.ContactCardPayload(
            destHashHex = sharedDestHex,
            displayName = "Charlie",
            publicKeyHex = sharedPkHex,
            introNote = "Voici mon ami Charlie",
        )
        val packed = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = lxmfDestBytes(recipient),
                sourceHash = lxmfDestBytes(sender),
                timestampSeconds = 1_700_000_010.0,
                title = "",
                content = LxmfContactCardCodec.buildFallbackBody(card),
                fields = LxmfContactCardCodec.encodeFields(card),
            ),
            sender,
        )

        val unpacked = LxmfCodec.unpackDirect(packed.fullBytes) { sender }
        assertNotNull(unpacked)
        assertTrue(unpacked.signatureValid)

        val decoded = LxmfContactCardCodec.decode(unpacked.fields, unpacked.content)
        assertNotNull(decoded)
        assertEquals(sharedDestHex, decoded.destHashHex)
        assertEquals("Charlie", decoded.displayName)
        assertEquals(sharedPkHex, decoded.publicKeyHex)
        assertEquals("Voici mon ami Charlie", decoded.introNote)
    }

    @Test
    fun spoofedPublicKeyInsideContactCardIsStripped() {
        val bob = RnsIdentity.generate()
        val mallory = RnsIdentity.generate()
        val bobDestHex = RelaisCryptoPrimitives.toHexLower(lxmfDestBytes(bob))
        val malloryPk = mallory.publicKey

        val spoofedFields = mapOf<Int, Any?>(
            LxmfConstants.FIELD_CONTACT_CARD to mapOf(
                LxmfConstants.CONTACT_DEST_HASH to RelaisCryptoPrimitives.hexToBytes(bobDestHex),
                LxmfConstants.CONTACT_NAME to "Bob".toByteArray(Charsets.UTF_8),
                LxmfConstants.CONTACT_PUBLIC_KEY to malloryPk,
            ),
        )
        val decoded = LxmfContactCardCodec.decode(spoofedFields)
        assertNotNull(decoded)
        assertEquals(bobDestHex, decoded.destHashHex)
        assertEquals("Bob", decoded.displayName)
        assertNull(decoded.publicKeyHex)
    }

    @Test
    fun fallbackBodyParsesLxmaUriWhenFieldMissing() {
        val charlie = RnsIdentity.generate()
        val destHex = RelaisCryptoPrimitives.toHexLower(lxmfDestBytes(charlie))
        val pkHex = RelaisCryptoPrimitives.toHexLower(charlie.publicKey)
        val body = "Contact partage\n${LxmaUriCodec.formatUri(destHex, "Charlie", pkHex)}"

        val decoded = LxmfContactCardCodec.decode(emptyMap(), body)
        assertNotNull(decoded)
        assertEquals(destHex, decoded.destHashHex)
        assertEquals("Charlie", decoded.displayName)
        assertEquals(pkHex, decoded.publicKeyHex)
    }
}
