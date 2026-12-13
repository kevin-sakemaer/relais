package fr.sakemaer.relais.data.repository

import fr.sakemaer.relais.data.db.ContactRow
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.ConversationType
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.LiveLocationSessionRow
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactRecord
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactsRepository
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.location.domain.usecase.LiveLocationSessionRepository
import fr.sakemaer.relais.features.onboarding.domain.usecase.OnboardingRepository
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict

class RelaisOnboardingRepository(
    private val identityDao: IdentityAndSettingsDao,
) : OnboardingRepository {
    override fun ensureLocalIdentity(displayName: String, avatarPath: String): Boolean =
        identityDao.resolveOrCreateIdentity(displayName) != null

    override fun completeOnboarding(displayName: String, avatarPath: String) {
        identityDao.updateProfile(displayName = displayName, avatarPath = avatarPath, markOnboarded = true)
    }
}

class RelaisContactsRepository(
    private val db: RelaisDatabase,
    private val contactsDao: ContactsAndGroupsDao,
    private val messagesDao: MessagesAndQueueDao,
) : ContactsRepository {

    override fun getContact(destHash: String): ContactRecord? =
        contactsDao.getContact(destHash)?.toDomain()

    override fun listTrustedContacts(): List<ContactRecord> =
        contactsDao.listContactsByTrust(ContactTrustState.TRUSTED).map { it.toDomain() }

    override fun listPendingRequests(): List<ContactRecord> =
        contactsDao.listContactsByTrust(ContactTrustState.REQUEST_PENDING).map { it.toDomain() }

    override fun listBlockedContacts(): List<ContactRecord> =
        contactsDao.listContactsByTrust(ContactTrustState.BLOCKED).map { it.toDomain() }

    override fun upsertTrustedContact(
        destHash: String,
        displayName: String,
        identityHash: String,
        publicKeyHex: String,
        verifiedAtMs: Long,
    ) {
        contactsDao.upsertContact(
            destHash = destHash,
            displayName = displayName,
            identityHash = identityHash,
            publicKeyHex = publicKeyHex,
            trustState = ContactTrustState.TRUSTED,
            verifiedAtMs = verifiedAtMs,
        )
    }

    override fun setTrustState(destHash: String, trustVerdict: TrustVerdict) {
        val dbState = when (trustVerdict) {
            TrustVerdict.TRUSTED -> ContactTrustState.TRUSTED
            TrustVerdict.REQUEST_PENDING -> ContactTrustState.REQUEST_PENDING
            TrustVerdict.BLOCKED -> ContactTrustState.BLOCKED
        }
        contactsDao.updateTrustState(destHash, dbState)
    }

    override fun renameContact(destHash: String, newName: String) {
        contactsDao.renameContact(destHash, newName)
    }

    override fun deleteContactAndHistory(destHash: String) {
        val paths = messagesDao.clearConversation(destHash)
        paths.forEach { db.vault.attachments.deleteFile(it) }
        contactsDao.deleteContact(destHash)
    }

    private fun ContactRow.toDomain(): ContactRecord = ContactRecord(
        destHash = destHash,
        displayName = displayName,
        avatarPath = avatarPath,
        identityHash = identityHash,
        publicKeyHex = publicKeyHex,
        trustVerdict = when (trustState) {
            ContactTrustState.TRUSTED -> TrustVerdict.TRUSTED
            ContactTrustState.REQUEST_PENDING -> TrustVerdict.REQUEST_PENDING
            ContactTrustState.BLOCKED -> TrustVerdict.BLOCKED
        },
        verifiedAtMs = verifiedAtMs,
    )
}

class RelaisLiveLocationSessionRepository(
    private val networkDao: NetworkAndCallsDao,
) : LiveLocationSessionRepository {

    override fun listActiveSessions(): List<LiveLocationSession> =
        networkDao.listActiveLiveLocationSessions().map {
            LiveLocationSession(
                conversationId = it.conversationId,
                isGroup = it.conversationType == ConversationType.GROUP,
                startedAtMs = it.startedAtMs,
                expiresAtMs = it.expiresAtMs,
                lastSentMs = it.lastSentMs,
                active = it.active,
            )
        }

    override fun upsertSession(session: LiveLocationSession) {
        networkDao.upsertLiveLocationSession(
            LiveLocationSessionRow(
                conversationId = session.conversationId,
                conversationType = if (session.isGroup) ConversationType.GROUP else ConversationType.DIRECT,
                startedAtMs = session.startedAtMs,
                expiresAtMs = session.expiresAtMs,
                lastSentMs = session.lastSentMs,
                active = session.active,
            ),
        )
    }

    override fun deactivateSession(conversationId: String) {
        networkDao.deactivateLiveLocationSession(conversationId)
    }
}
