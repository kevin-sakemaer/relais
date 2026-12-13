package fr.sakemaer.relais.features.groups.data

import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.GroupMemberRow
import fr.sakemaer.relais.data.db.GroupMembershipState
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.groups.domain.usecase.GroupMemberInfo
import fr.sakemaer.relais.features.groups.domain.usecase.GroupsRepository
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.service.RelaisOutboundGateway

class RelaisGroupsRepository(
    private val db: RelaisDatabase,
    private val identityDao: IdentityAndSettingsDao,
    private val contactsDao: ContactsAndGroupsDao,
    private val messagesDao: MessagesAndQueueDao,
    private val gateway: RelaisOutboundGateway,
) : GroupsRepository {

    override fun getLocalIdentityInfo(): Triple<String, String, String>? {
        val row = identityDao.getLocalIdentityRow() ?: return null
        return Triple(row.lxmfDestHash.lowercase(), row.displayName, row.publicKeyHex.lowercase())
    }

    override fun createJoinedGroup(groupIdHex: String, name: String, members: List<GroupMemberInfo>) {
        contactsDao.upsertGroup(groupIdHex, name, GroupMembershipState.JOINED)
        contactsDao.upsertGroupMembers(
            groupIdHex,
            members.map { GroupMemberRow(groupIdHex, it.destHash, it.displayName, it.publicKeyHex, it.active) },
        )
    }

    override fun setGroupMembershipState(groupIdHex: String, state: GroupMembershipVerdict) {
        val existing = contactsDao.getGroup(groupIdHex) ?: return
        val dbState = when (state) {
            GroupMembershipVerdict.INVITED -> GroupMembershipState.INVITED
            GroupMembershipVerdict.JOINED -> GroupMembershipState.JOINED
            GroupMembershipVerdict.LEFT -> GroupMembershipState.LEFT
        }
        contactsDao.upsertGroup(groupIdHex, existing.name, dbState, existing.invitedByHash, existing.avatarPath)
    }

    override fun renameGroup(groupIdHex: String, newName: String) {
        val existing = contactsDao.getGroup(groupIdHex) ?: return
        contactsDao.upsertGroup(groupIdHex, newName, existing.membershipState, existing.invitedByHash, existing.avatarPath)
    }

    override fun addMembers(groupIdHex: String, members: List<GroupMemberInfo>) {
        contactsDao.upsertGroupMembers(
            groupIdHex,
            members.map { GroupMemberRow(groupIdHex, it.destHash, it.displayName, it.publicKeyHex, it.active) },
        )
    }

    override fun listActiveMembers(groupIdHex: String): List<GroupMemberInfo> =
        contactsDao.listGroupMembers(groupIdHex, activeOnly = true).map {
            GroupMemberInfo(it.memberDestHash, it.displayName, it.publicKeyHex, it.active)
        }

    override fun deleteGroupAndMessages(groupIdHex: String) {
        val paths = messagesDao.clearConversation(groupIdHex)
        paths.forEach { db.vault.attachments.deleteFile(it) }
        contactsDao.deleteGroup(groupIdHex)
    }

    override fun sendGroupControl(envelope: LxmfGroupCodec.GroupEnvelope, targetDests: List<String>) {
        gateway.sendGroupControl(envelope, targetDests)
    }
}
