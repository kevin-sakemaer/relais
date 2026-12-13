package fr.sakemaer.relais.features.groups.domain.model

enum class GroupMembershipStatus {
    INVITED,
    JOINED,
    LEFT,
}

data class GroupModel(
    val groupId: String,
    val name: String,
    val avatarPath: String,
    val membershipStatus: GroupMembershipStatus,
    val invitedByHash: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val supportsReadReceipts: Boolean,
)

data class GroupMemberModel(
    val groupId: String,
    val memberDestHash: String,
    val displayName: String,
    val publicKeyHex: String,
    val active: Boolean,
)
