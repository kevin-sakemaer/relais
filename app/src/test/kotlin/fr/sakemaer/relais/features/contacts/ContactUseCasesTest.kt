package fr.sakemaer.relais.features.contacts

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.features.contacts.domain.usecase.AddOrUpdateContactUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactCardSenderPort
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactRecord
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactsRepository
import fr.sakemaer.relais.features.contacts.domain.usecase.IntroduceTwoContactsUseCase
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactUseCasesTest {

    private class FakeContactsRepo : ContactsRepository {
        val map = LinkedHashMap<String, ContactRecord>()
        override fun getContact(destHash: String) = map[destHash.lowercase()]
        override fun listTrustedContacts() = map.values.filter { it.trustVerdict == TrustVerdict.TRUSTED }
        override fun listPendingRequests() = map.values.filter { it.trustVerdict == TrustVerdict.REQUEST_PENDING }
        override fun listBlockedContacts() = map.values.filter { it.trustVerdict == TrustVerdict.BLOCKED }
        override fun upsertTrustedContact(destHash: String, displayName: String, identityHash: String, publicKeyHex: String, verifiedAtMs: Long) {
            map[destHash.lowercase()] = ContactRecord(destHash.lowercase(), displayName, "", identityHash, publicKeyHex, TrustVerdict.TRUSTED, verifiedAtMs)
        }
        override fun setTrustState(destHash: String, trustVerdict: TrustVerdict) {
            map[destHash.lowercase()]?.let { map[destHash.lowercase()] = it.copy(trustVerdict = trustVerdict) }
        }
        override fun deleteContactAndHistory(destHash: String) {
            map.remove(destHash.lowercase())
        }
    }

    private fun destOf(id: RnsIdentity): String = RelaisCryptoPrimitives.toHexLower(
        RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY),
    )

    @Test
    fun introduceTwoContactsSendsEachCardToTheOtherWithPublicKeys() = runBlocking {
        val repo = FakeContactsRepo()
        val bob = RnsIdentity.generate()
        val charlie = RnsIdentity.generate()
        val bobDest = destOf(bob)
        val charlieDest = destOf(charlie)
        val bobPk = RelaisCryptoPrimitives.toHexLower(bob.publicKey)
        val charliePk = RelaisCryptoPrimitives.toHexLower(charlie.publicKey)

        val add = AddOrUpdateContactUseCase(repo)
        val bobRec = add.executeFromQrOrUri(LxmaUriCodec.formatUri(bobDest, "Bob", bobPk))
        val charlieRec = add.executeFromQrOrUri(LxmaUriCodec.formatUri(charlieDest, "Charlie", charliePk))
        assertNotNull(bobRec)
        assertNotNull(charlieRec)
        assertEquals(bobPk, bobRec!!.publicKeyHex)

        val sent = ArrayList<Pair<String, LxmfContactCardCodec.ContactCardPayload>>()
        val sender = object : ContactCardSenderPort {
            override suspend fun sendContactCard(recipientDestHash: String, card: LxmfContactCardCodec.ContactCardPayload): Boolean {
                sent += recipientDestHash to card
                return true
            }
        }
        val introduce = IntroduceTwoContactsUseCase(repo, sender)
        val result = introduce.execute(bobDest, charlieDest, "Meet each other!")
        assertTrue(result.bothSucceeded)
        assertEquals(2, sent.size)
        assertEquals(bobDest, sent[0].first)
        assertEquals(charlieDest, sent[0].second.destHashHex)
        assertEquals(charliePk, sent[0].second.publicKeyHex)
        assertEquals(charlieDest, sent[1].first)
        assertEquals(bobDest, sent[1].second.destHashHex)
        assertEquals(bobPk, sent[1].second.publicKeyHex)
    }
}
