package fr.sakemaer.relais.desktop.data

import fr.sakemaer.relais.shared.core.SharedBackupCodec
import fr.sakemaer.relais.shared.core.SharedBackupContactEntry
import fr.sakemaer.relais.shared.core.SharedBackupGroupEntry
import fr.sakemaer.relais.shared.core.SharedBackupGroupMember
import fr.sakemaer.relais.shared.core.SharedBackupPayload

class DesktopBackupService(
    private val identityDao: DesktopIdentityNetworkDao,
    private val contactsDao: DesktopContactsGroupsDao,
) {
    fun exportEncrypted(passphrase: String): ByteArray {
        val local = identityDao.getLocalIdentityRow() ?: error("No local identity")
        val contacts = (contactsDao.listContactsByTrust("TRUSTED") + contactsDao.listContactsByTrust("BLOCKED")).map { c ->
            SharedBackupContactEntry(
                destHash = c.destHash,
                displayName = c.displayName,
                identityHash = c.identityHash,
                publicKeyHex = c.publicKeyHex,
                trustState = if (c.isBlocked) "BLOCKED" else "TRUSTED",
            )
        }
        val groups = contactsDao.listGroups("ACTIVE").map { g ->
            val members = contactsDao.listGroupMembers(g.groupId).map { m ->
                SharedBackupGroupMember(m.memberDestHash, m.displayName, m.publicKeyHex)
            }
            SharedBackupGroupEntry(g.groupId, g.name, members)
        }
        return SharedBackupCodec.encrypt(
            SharedBackupPayload(local.displayName, local.privateKeyHex, contacts, groups),
            passphrase.toCharArray(),
        )
    }

    fun importEncrypted(bytes: ByteArray, passphrase: String): Boolean {
        val payload = SharedBackupCodec.decrypt(bytes, passphrase.toCharArray()) ?: return false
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
