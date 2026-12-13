package fr.sakemaer.relais.features.contacts.domain.usecase

import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict

data class ContactRecord(
    val destHash: String,
    val displayName: String,
    val avatarPath: String,
    val identityHash: String,
    val publicKeyHex: String,
    val trustVerdict: TrustVerdict,
    val verifiedAtMs: Long,
)

interface ContactsRepository {
    fun getContact(destHash: String): ContactRecord?
    fun listTrustedContacts(): List<ContactRecord>
    fun listPendingRequests(): List<ContactRecord>
    fun listBlockedContacts(): List<ContactRecord>
    fun upsertTrustedContact(
        destHash: String,
        displayName: String,
        identityHash: String = "",
        publicKeyHex: String = "",
        verifiedAtMs: Long = 0L,
    )
    fun setTrustState(destHash: String, trustVerdict: TrustVerdict)
    fun renameContact(destHash: String, newName: String) {}
    fun deleteContactAndHistory(destHash: String)
}

interface ContactCardSenderPort {
    suspend fun sendContactCard(
        recipientDestHash: String,
        card: LxmfContactCardCodec.ContactCardPayload,
    ): Boolean
}

class AddOrUpdateContactUseCase(
    private val contactsRepository: ContactsRepository,
) {
    fun executeFromQrOrUri(
        rawPayload: String,
        overrideName: String? = null,
        verifiedAtMs: Long = 0L,
    ): ContactRecord? {
        val parsed = LxmaUriCodec.parseUriOrHex(rawPayload) ?: return null
        val existing = contactsRepository.getContact(parsed.destHashHex)
        val finalName = overrideName?.trim()?.takeIf { it.isNotEmpty() }
            ?: parsed.displayName?.takeIf { it.isNotEmpty() }
            ?: existing?.displayName?.takeIf { it.isNotEmpty() }
            ?: parsed.destHashHex.take(8)
        val finalPk = parsed.publicKeyHex ?: existing?.publicKeyHex.orEmpty()
        contactsRepository.upsertTrustedContact(
            destHash = parsed.destHashHex,
            displayName = finalName,
            identityHash = existing?.identityHash.orEmpty(),
            publicKeyHex = finalPk,
            verifiedAtMs = verifiedAtMs,
        )
        return contactsRepository.getContact(parsed.destHashHex)
    }

    fun executeDirect(
        destHash: String,
        displayName: String,
        publicKeyHex: String? = null,
        identityHash: String = "",
    ): ContactRecord? {
        val cleanDest = LxmaUriCodec.normalizeDestHashHex(destHash) ?: return null
        val verifiedPk = publicKeyHex
            ?.takeIf { LxmaUriCodec.isPublicKeyMatchingLxmfDest(it, cleanDest) }
            .orEmpty()
        contactsRepository.upsertTrustedContact(
            destHash = cleanDest,
            displayName = displayName.trim().ifBlank { cleanDest.take(8) },
            identityHash = identityHash.trim().lowercase(),
            publicKeyHex = verifiedPk,
        )
        return contactsRepository.getContact(cleanDest)
    }
}

class AcceptMessageRequestUseCase(private val contactsRepository: ContactsRepository) {
    fun accept(destHash: String) = contactsRepository.setTrustState(destHash, TrustVerdict.TRUSTED)
    fun block(destHash: String) = contactsRepository.setTrustState(destHash, TrustVerdict.BLOCKED)
    fun delete(destHash: String) = contactsRepository.deleteContactAndHistory(destHash)
}

class ShareContactCardUseCase(
    private val contactsRepository: ContactsRepository,
    private val sender: ContactCardSenderPort,
) {
    suspend fun execute(
        recipientDestHash: String,
        sharedContactDestHash: String,
        introNote: String = "",
    ): Boolean {
        val target = contactsRepository.getContact(sharedContactDestHash) ?: return false
        val card = LxmfContactCardCodec.ContactCardPayload(
            destHashHex = target.destHash,
            displayName = target.displayName,
            publicKeyHex = target.publicKeyHex.takeIf { it.length == 128 },
            introNote = introNote.trim(),
        )
        return sender.sendContactCard(recipientDestHash, card)
    }
}

/**
 * Introduces two trusted contacts to each other in one gesture:
 * sends Contact B's card to C and Contact C's card to B.
 * Both parties still explicitly confirm by tapping "Add".
 */
class IntroduceTwoContactsUseCase(
    private val contactsRepository: ContactsRepository,
    private val sender: ContactCardSenderPort,
) {
    data class Result(val sentToFirst: Boolean, val sentToSecond: Boolean) {
        val bothSucceeded: Boolean get() = sentToFirst && sentToSecond
    }

    suspend fun execute(
        firstContactDestHash: String,
        secondContactDestHash: String,
        introNote: String = "",
    ): Result {
        val first = contactsRepository.getContact(firstContactDestHash)
            ?: return Result(false, false)
        val second = contactsRepository.getContact(secondContactDestHash)
            ?: return Result(false, false)
        if (first.destHash == second.destHash) return Result(false, false)

        val cleanNote = introNote.trim()
        val cardOfSecond = LxmfContactCardCodec.ContactCardPayload(
            destHashHex = second.destHash,
            displayName = second.displayName,
            publicKeyHex = second.publicKeyHex.takeIf { it.length == 128 },
            introNote = cleanNote,
        )
        val cardOfFirst = LxmfContactCardCodec.ContactCardPayload(
            destHashHex = first.destHash,
            displayName = first.displayName,
            publicKeyHex = first.publicKeyHex.takeIf { it.length == 128 },
            introNote = cleanNote,
        )
        val sentToFirst = sender.sendContactCard(first.destHash, cardOfSecond)
        val sentToSecond = sender.sendContactCard(second.destHash, cardOfFirst)
        return Result(sentToFirst = sentToFirst, sentToSecond = sentToSecond)
    }
}

class RenameContactUseCase(private val contactsRepository: ContactsRepository) {
    fun execute(destHash: String, rawNewName: String): Boolean {
        val cleanDest = LxmaUriCodec.normalizeDestHashHex(destHash) ?: return false
        val cleanName = rawNewName.trim().take(40)
        if (cleanName.isEmpty()) return false
        contactsRepository.getContact(cleanDest) ?: return false
        contactsRepository.renameContact(cleanDest, cleanName)
        return true
    }

    fun clearCustomName(destHash: String): Boolean {
        val cleanDest = LxmaUriCodec.normalizeDestHashHex(destHash) ?: return false
        contactsRepository.getContact(cleanDest) ?: return false
        contactsRepository.renameContact(cleanDest, "")
        return true
    }
}
