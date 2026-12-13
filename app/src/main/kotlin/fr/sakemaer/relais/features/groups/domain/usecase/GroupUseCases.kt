package fr.sakemaer.relais.features.groups.domain.usecase

import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactsRepository
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import java.security.SecureRandom

data class GroupMemberInfo(
    val destHash: String,
    val displayName: String,
    val publicKeyHex: String,
    val active: Boolean,
)

interface GroupsRepository {
    fun getLocalIdentityInfo(): Triple<String, String, String>? // (destHash, displayName, publicKeyHex)
    fun createJoinedGroup(
        groupIdHex: String,
        name: String,
        members: List<GroupMemberInfo>,
    )
    fun setGroupMembershipState(groupIdHex: String, state: GroupMembershipVerdict)
    fun renameGroup(groupIdHex: String, newName: String)
    fun addMembers(groupIdHex: String, members: List<GroupMemberInfo>)
    fun listActiveMembers(groupIdHex: String): List<GroupMemberInfo>
    fun deleteGroupAndMessages(groupIdHex: String)
    fun sendGroupControl(envelope: LxmfGroupCodec.GroupEnvelope, targetDests: List<String>)
}

class CreateGroupUseCase(
    private val contactsRepository: ContactsRepository,
    private val groupsRepository: GroupsRepository,
    private val random: SecureRandom = SecureRandom(),
) {
    fun execute(rawName: String, memberDestHashes: List<String>): String? {
        val cleanName = rawName.trim().take(LxmfGroupCodec.MAX_GROUP_NAME_CHARS)
        val local = groupsRepository.getLocalIdentityInfo() ?: return null
        if (cleanName.isEmpty()) return null

        val trustedSelected = memberDestHashes
            .mapNotNull { LxmaUriCodec.normalizeDestHashHex(it) }
            .distinct()
            .filter { it != local.first.lowercase() }
            .mapNotNull { dest ->
                contactsRepository.getContact(dest)?.takeIf { it.trustVerdict == TrustVerdict.TRUSTED }
            }
            .take(LxmfGroupCodec.MAX_GROUP_MEMBERS - 1)
        if (trustedSelected.isEmpty()) return null

        val idBytes = ByteArray(16).also { random.nextBytes(it) }
        val groupIdHex = idBytes.joinToString("") { "%02x".format(it) }

        val allMembers = buildList {
            add(GroupMemberInfo(local.first, local.second, local.third, active = true))
            trustedSelected.forEach { c ->
                add(GroupMemberInfo(c.destHash, c.displayName, c.publicKeyHex, active = true))
            }
        }
        groupsRepository.createJoinedGroup(groupIdHex, cleanName, allMembers)

        val envelope = LxmfGroupCodec.GroupEnvelope(
            groupIdHex = groupIdHex,
            action = LxmfGroupCodec.GroupAction.INVITE,
            groupName = cleanName,
            members = allMembers.map {
                LxmfGroupCodec.GroupMemberDescriptor(
                    destHashHex = it.destHash,
                    displayName = it.displayName,
                    publicKeyHex = it.publicKeyHex.takeIf { pk -> pk.length == 128 },
                )
            },
            actorDestHashHex = local.first,
        )
        groupsRepository.sendGroupControl(envelope, trustedSelected.map { it.destHash })
        return groupIdHex
    }
}

class RespondToGroupInviteUseCase(
    private val groupsRepository: GroupsRepository,
) {
    fun join(groupIdHex: String) {
        groupsRepository.setGroupMembershipState(groupIdHex, GroupMembershipVerdict.JOINED)
    }

    fun decline(groupIdHex: String) {
        groupsRepository.deleteGroupAndMessages(groupIdHex)
    }
}

class ManageGroupMembersUseCase(
    private val contactsRepository: ContactsRepository,
    private val groupsRepository: GroupsRepository,
) {
    fun rename(groupIdHex: String, newName: String): Boolean {
        val clean = newName.trim().take(LxmfGroupCodec.MAX_GROUP_NAME_CHARS)
        val local = groupsRepository.getLocalIdentityInfo() ?: return false
        if (clean.isEmpty()) return false
        groupsRepository.renameGroup(groupIdHex, clean)
        val targets = groupsRepository.listActiveMembers(groupIdHex)
            .map { it.destHash }
            .filter { it != local.first.lowercase() }
        groupsRepository.sendGroupControl(
            LxmfGroupCodec.GroupEnvelope(
                groupIdHex = groupIdHex,
                action = LxmfGroupCodec.GroupAction.RENAME,
                groupName = clean,
                actorDestHashHex = local.first,
            ),
            targets,
        )
        return true
    }

    fun addMember(groupIdHex: String, contactDestHash: String): Boolean {
        val local = groupsRepository.getLocalIdentityInfo() ?: return false
        val contact = contactsRepository.getContact(contactDestHash)
            ?.takeIf { it.trustVerdict == TrustVerdict.TRUSTED } ?: return false
        val existing = groupsRepository.listActiveMembers(groupIdHex)
        if (existing.size >= LxmfGroupCodec.MAX_GROUP_MEMBERS) return false
        if (existing.any { it.destHash.equals(contact.destHash, ignoreCase = true) }) return false

        val added = GroupMemberInfo(contact.destHash, contact.displayName, contact.publicKeyHex, active = true)
        groupsRepository.addMembers(groupIdHex, listOf(added))
        val updatedMembers = existing + added
        val targets = updatedMembers.map { it.destHash }.filter { it != local.first.lowercase() }
        groupsRepository.sendGroupControl(
            LxmfGroupCodec.GroupEnvelope(
                groupIdHex = groupIdHex,
                action = LxmfGroupCodec.GroupAction.MEMBER_ADD,
                members = updatedMembers.map {
                    LxmfGroupCodec.GroupMemberDescriptor(it.destHash, it.displayName, it.publicKeyHex.takeIf { pk -> pk.length == 128 })
                },
                actorDestHashHex = local.first,
            ),
            targets,
        )
        return true
    }

    fun leave(groupIdHex: String) {
        val local = groupsRepository.getLocalIdentityInfo()
        val targets = groupsRepository.listActiveMembers(groupIdHex)
            .map { it.destHash }
            .filter { it != local?.first?.lowercase() }
        if (local != null && targets.isNotEmpty()) {
            groupsRepository.sendGroupControl(
                LxmfGroupCodec.GroupEnvelope(
                    groupIdHex = groupIdHex,
                    action = LxmfGroupCodec.GroupAction.MEMBER_LEAVE,
                    actorDestHashHex = local.first,
                ),
                targets,
            )
        }
        groupsRepository.setGroupMembershipState(groupIdHex, GroupMembershipVerdict.LEFT)
    }
}
