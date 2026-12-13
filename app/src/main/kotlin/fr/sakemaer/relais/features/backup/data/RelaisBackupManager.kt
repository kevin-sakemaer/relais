package fr.sakemaer.relais.features.backup.data

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.GroupMemberRow
import fr.sakemaer.relais.data.db.GroupMembershipState
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.features.backup.domain.BackupContactEntry
import fr.sakemaer.relais.features.backup.domain.BackupGroupEntry
import fr.sakemaer.relais.features.backup.domain.BackupGroupMemberEntry
import fr.sakemaer.relais.features.backup.domain.RelaisBackupCodec
import fr.sakemaer.relais.features.backup.domain.RelaisBackupPayload

class RelaisBackupManager(
    private val identityDao: IdentityAndSettingsDao,
    private val contactsDao: ContactsAndGroupsDao,
) {
    fun exportEncrypted(passphrase: CharArray): ByteArray? {
        val row = identityDao.getLocalIdentityRow() ?: return null
        val id = identityDao.resolveOrCreateIdentity(row.displayName) ?: return null
        val privBytes = id.getPrivateKeyBytes()
        val privHex = RelaisCryptoPrimitives.toHexLower(privBytes)
        RelaisCryptoPrimitives.wipeBytes(privBytes)

        val contacts = contactsDao.listAllContacts().map { c ->
            BackupContactEntry(c.destHash, c.displayName, c.identityHash, c.publicKeyHex, c.trustState.code)
        }
        val groups = contactsDao.listGroups()
            .filter { it.membershipState == GroupMembershipState.JOINED }
            .map { g ->
                val members = contactsDao.listGroupMembers(g.groupId, activeOnly = true).map { m ->
                    BackupGroupMemberEntry(m.memberDestHash, m.displayName, m.publicKeyHex)
                }
                BackupGroupEntry(g.groupId, g.name, members)
            }
        return RelaisBackupCodec.encrypt(
            RelaisBackupPayload(row.displayName, privHex, contacts, groups),
            passphrase,
        )
    }

    fun importEncrypted(bytes: ByteArray, passphrase: CharArray, markOnboarded: Boolean = true): Boolean {
        val payload = RelaisBackupCodec.decrypt(bytes, passphrase) ?: return false
        val privBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(payload.privateKeyHex) }.getOrNull()
            ?: return false
        if (privBytes.size != RnsIdentity.PRIVATE_KEY_BYTES) {
            RelaisCryptoPrimitives.wipeBytes(privBytes)
            return false
        }
        val id = runCatching { RnsIdentity.fromPrivateKey(privBytes) }.getOrNull()
        RelaisCryptoPrimitives.wipeBytes(privBytes)
        if (id == null) return false

        if (!identityDao.saveImportedIdentity(id, payload.displayName, markOnboarded = markOnboarded)) {
            id.wipe()
            return false
        }
        id.wipe()

        for (c in payload.contacts) {
            contactsDao.upsertContact(
                destHash = c.destHash,
                displayName = c.displayName,
                identityHash = c.identityHash,
                publicKeyHex = c.publicKeyHex,
                trustState = ContactTrustState.fromCode(c.trustState),
            )
        }
        for (g in payload.groups) {
            contactsDao.upsertGroup(g.groupId, g.name, GroupMembershipState.JOINED)
            contactsDao.upsertGroupMembers(
                g.groupId,
                g.members.map { GroupMemberRow(g.groupId, it.destHash, it.displayName, it.publicKeyHex, true) },
            )
        }
        return true
    }
}
