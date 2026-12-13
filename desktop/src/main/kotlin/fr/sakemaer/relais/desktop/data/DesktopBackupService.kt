package fr.sakemaer.relais.desktop.data

import fr.sakemaer.relais.core.backup.BackupContactEntry
import fr.sakemaer.relais.core.backup.BackupGroupEntry
import fr.sakemaer.relais.core.backup.BackupGroupMemberEntry
import fr.sakemaer.relais.core.backup.RelaisBackupCodec
import fr.sakemaer.relais.core.backup.RelaisBackupPayload

class DesktopBackupService(
    private val identityDao: DesktopIdentityNetworkDao,
    private val contactsDao: DesktopContactsGroupsDao,
) {
    fun exportEncrypted(passphrase: String): ByteArray {
        val local = identityDao.getLocalIdentityRow() ?: error("No local identity")
        val contacts = (contactsDao.listContactsByTrust("TRUSTED") + contactsDao.listContactsByTrust("BLOCKED")).map { c ->
            BackupContactEntry(
                destHash = c.destHash,
                displayName = c.displayName,
                identityHash = c.identityHash,
                publicKeyHex = c.publicKeyHex,
                trustState = if (c.isBlocked) "BLOCKED" else "TRUSTED",
            )
        }
        val groups = contactsDao.listGroups("ACTIVE").map { g ->
            val members = contactsDao.listGroupMembers(g.groupId).map { m ->
                BackupGroupMemberEntry(m.memberDestHash, m.displayName, m.publicKeyHex)
            }
            BackupGroupEntry(g.groupId, g.name, members)
        }
        return RelaisBackupCodec.encrypt(
            RelaisBackupPayload(local.displayName, local.privateKeyHex, contacts, groups),
            passphrase.toCharArray(),
        )
    }

    fun importEncrypted(bytes: ByteArray, passphrase: String): Boolean {
        val payload = RelaisBackupCodec.decrypt(bytes, passphrase.toCharArray()) ?: return false
        if (payload.privateKeyHex.length != 128) return false
        identityDao.restoreIdentity(payload.displayName, payload.privateKeyHex)
        for (c in payload.contacts) {
            contactsDao.upsertContact(
                destHash = c.destHash,
                displayName = c.displayName,
                identityHash = c.identityHash,
                publicKeyHex = c.publicKeyHex,
                trustState = c.trustState.ifBlank { "TRUSTED" },
            )
        }
        for (g in payload.groups) {
            contactsDao.upsertGroup(g.groupId, g.name, "ACTIVE")
            for (m in g.members) {
                contactsDao.addGroupMember(g.groupId, m.destHash, m.displayName, m.publicKeyHex)
            }
        }
        return true
    }
}
