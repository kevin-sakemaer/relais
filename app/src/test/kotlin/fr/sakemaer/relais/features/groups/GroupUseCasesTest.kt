package fr.sakemaer.relais.features.groups

import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactRecord
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactsRepository
import fr.sakemaer.relais.features.groups.domain.usecase.CreateGroupUseCase
import fr.sakemaer.relais.features.groups.domain.usecase.GroupMemberInfo
import fr.sakemaer.relais.features.groups.domain.usecase.GroupsRepository
import fr.sakemaer.relais.features.groups.domain.usecase.ManageGroupMembersUseCase
import fr.sakemaer.relais.features.groups.domain.usecase.RespondToGroupInviteUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupUseCasesTest {

    private class FakeContactsRepo : ContactsRepository {
        val map = LinkedHashMap<String, ContactRecord>()
        override fun getContact(destHash: String) = map[destHash.lowercase()]
        override fun listTrustedContacts() = map.values.filter { it.trustVerdict == TrustVerdict.TRUSTED }
        override fun listPendingRequests() = emptyList<ContactRecord>()
        override fun listBlockedContacts() = emptyList<ContactRecord>()
        override fun upsertTrustedContact(destHash: String, displayName: String, identityHash: String, publicKeyHex: String, verifiedAtMs: Long) {
            map[destHash.lowercase()] = ContactRecord(destHash.lowercase(), displayName, "", identityHash, publicKeyHex, TrustVerdict.TRUSTED, verifiedAtMs)
        }
        override fun setTrustState(destHash: String, trustVerdict: TrustVerdict) {}
        override fun deleteContactAndHistory(destHash: String) {}
    }

    private class FakeGroupsRepo(private val localDest: String) : GroupsRepository {
        val groups = HashMap<String, Pair<String, GroupMembershipVerdict>>()
        val members = HashMap<String, MutableList<GroupMemberInfo>>()
        val sentControls = ArrayList<Pair<LxmfGroupCodec.GroupEnvelope, List<String>>>()

        override fun getLocalIdentityInfo() = Triple(localDest, "Alice", "00".repeat(64))
        override fun createJoinedGroup(groupIdHex: String, name: String, members: List<GroupMemberInfo>) {
            groups[groupIdHex] = name to GroupMembershipVerdict.JOINED
            this.members[groupIdHex] = members.toMutableList()
        }
        override fun setGroupMembershipState(groupIdHex: String, state: GroupMembershipVerdict) {
            groups[groupIdHex]?.let { groups[groupIdHex] = it.first to state }
        }
        override fun renameGroup(groupIdHex: String, newName: String) {
            groups[groupIdHex]?.let { groups[groupIdHex] = newName to it.second }
        }
        override fun addMembers(groupIdHex: String, members: List<GroupMemberInfo>) {
            this.members.getOrPut(groupIdHex) { mutableListOf() }.addAll(members)
        }
        override fun listActiveMembers(groupIdHex: String) = members[groupIdHex].orEmpty()
        override fun deleteGroupAndMessages(groupIdHex: String) {
            groups.remove(groupIdHex); members.remove(groupIdHex)
        }
        override fun sendGroupControl(envelope: LxmfGroupCodec.GroupEnvelope, targetDests: List<String>) {
            sentControls += envelope to targetDests
        }
    }

    @Test
    fun createRenameAddAndLeaveGroupFanOutProperly() {
        val local = "11".repeat(16)
        val bob = "22".repeat(16)
        val charlie = "33".repeat(16)
        val contacts = FakeContactsRepo().apply {
            upsertTrustedContact(bob, "Bob", "", "", 0L)
            upsertTrustedContact(charlie, "Charlie", "", "", 0L)
        }
        val groupsRepo = FakeGroupsRepo(local)

        val gid = CreateGroupUseCase(contacts, groupsRepo).execute("Rando", listOf(bob))
        assertNotNull(gid)
        assertEquals(2, groupsRepo.listActiveMembers(gid!!).size)
        assertEquals(LxmfGroupCodec.GroupAction.INVITE, groupsRepo.sentControls.last().first.action)
        assertEquals(listOf(bob), groupsRepo.sentControls.last().second)

        val manage = ManageGroupMembersUseCase(contacts, groupsRepo)
        assertTrue(manage.addMember(gid, charlie))
        assertEquals(3, groupsRepo.listActiveMembers(gid).size)
        assertTrue(manage.rename(gid, "Rando Vercors"))
        assertEquals("Rando Vercors", groupsRepo.groups[gid]?.first)
        manage.leave(gid)
        assertEquals(GroupMembershipVerdict.LEFT, groupsRepo.groups[gid]?.second)

        RespondToGroupInviteUseCase(groupsRepo).join(gid)
        assertEquals(GroupMembershipVerdict.JOINED, groupsRepo.groups[gid]?.second)
    }
}
