package fr.sakemaer.relais.features.contacts.domain.model

enum class ContactTrustLevel {
    TRUSTED,
    REQUEST_PENDING,
    BLOCKED,
}

data class ContactModel(
    val destHash: String,
    val displayName: String,
    val avatarPath: String,
    val identityHash: String,
    val publicKeyHex: String,
    val trustLevel: ContactTrustLevel,
    val verifiedAtMs: Long,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val supportsReadReceipts: Boolean,
    val announcedName: String,
    val customName: String,
    val supportsTypingIndicators: Boolean = false,
)
