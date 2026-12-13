package fr.sakemaer.relais.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

class ContactsAndGroupsDao(private val db: RelaisDatabase) {

    fun getContact(destHash: String): ContactRow? {
        val clean = destHash.trim().lowercase()
        db.readableDatabase.rawQuery(
            """
            SELECT dest_hash, display_name, avatar_path, identity_hash, public_key_hex,
                   trust_state, verified_at_ms, created_at_ms, updated_at_ms, supports_read_receipts, custom_name, capabilities_mask
            FROM contacts WHERE dest_hash = ?
            """.trimIndent(),
            arrayOf(clean),
        ).use { c ->
            return if (c.moveToFirst()) readContact(c) else null
        }
    }

    fun listContactsByTrust(trustState: ContactTrustState): List<ContactRow> {
        val out = ArrayList<ContactRow>()
        db.readableDatabase.rawQuery(
            """
            SELECT dest_hash, display_name, avatar_path, identity_hash, public_key_hex,
                   trust_state, verified_at_ms, created_at_ms, updated_at_ms, supports_read_receipts, custom_name, capabilities_mask
            FROM contacts WHERE trust_state = ?
            ORDER BY LOWER(CASE WHEN custom_name != '' THEN custom_name ELSE display_name END) ASC
            """.trimIndent(),
            arrayOf(trustState.code),
        ).use { c ->
            while (c.moveToNext()) out.add(readContact(c))
        }
        return out
    }

    fun listAllContacts(): List<ContactRow> {
        val out = ArrayList<ContactRow>()
        db.readableDatabase.rawQuery(
            """
            SELECT dest_hash, display_name, avatar_path, identity_hash, public_key_hex,
                   trust_state, verified_at_ms, created_at_ms, updated_at_ms, supports_read_receipts, custom_name, capabilities_mask
            FROM contacts ORDER BY updated_at_ms DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) out.add(readContact(c))
        }
        return out
    }

    fun upsertContact(
        destHash: String,
        displayName: String,
        identityHash: String = "",
        publicKeyHex: String = "",
        trustState: ContactTrustState,
        avatarPath: String = "",
        verifiedAtMs: Long = 0L,
    ) {
        val clean = destHash.trim().lowercase()
        val now = System.currentTimeMillis()
        val existing = getContact(clean)
        val cv = ContentValues().apply {
            put("dest_hash", clean)
            put("display_name", displayName.trim().ifBlank { existing?.announcedName ?: clean.take(8) })
            put("avatar_path", avatarPath.ifBlank { existing?.avatarPath.orEmpty() })
            put("identity_hash", identityHash.trim().lowercase().ifBlank { existing?.identityHash.orEmpty() })
            put("public_key_hex", publicKeyHex.trim().lowercase().ifBlank { existing?.publicKeyHex.orEmpty() })
            put("trust_state", trustState.code)
            put("verified_at_ms", if (verifiedAtMs > 0L) verifiedAtMs else (existing?.verifiedAtMs ?: 0L))
            put("created_at_ms", existing?.createdAtMs ?: now)
            put("updated_at_ms", now)
            put("supports_read_receipts", if (existing?.supportsReadReceipts == true) 1 else 0)
            put("custom_name", existing?.customName.orEmpty())
            put("capabilities_mask", existing?.capabilitiesMask ?: 0)
        }
        db.writableDatabase.insertWithOnConflict("contacts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("contacts")
    }

    fun markSupportsReadReceipts(destHash: String) {
        markPeerCapabilities(destHash, 1)
    }

    fun markPeerCapabilities(destHash: String, mask: Int) {
        val clean = destHash.trim().lowercase()
        if (clean.isBlank() || mask == 0) return
        val existing = getContact(clean) ?: return
        val merged = existing.capabilitiesMask or mask
        val supportsRead = existing.supportsReadReceipts || ((merged and 1) != 0)
        if (merged == existing.capabilitiesMask && supportsRead == existing.supportsReadReceipts) return
        val cv = ContentValues().apply {
            put("capabilities_mask", merged)
            put("supports_read_receipts", if (supportsRead) 1 else 0)
        }
        val updated = db.writableDatabase.update("contacts", cv, "dest_hash = ?", arrayOf(clean))
        if (updated > 0) db.notifyChanged("contacts")
    }

    fun updateTrustState(destHash: String, trustState: ContactTrustState) {
        val cv = ContentValues().apply {
            put("trust_state", trustState.code)
            put("updated_at_ms", System.currentTimeMillis())
        }
        db.writableDatabase.update("contacts", cv, "dest_hash = ?", arrayOf(destHash.trim().lowercase()))
        db.notifyChanged("contacts")
    }

    fun renameContact(destHash: String, newName: String) {
        val clean = destHash.trim().lowercase()
        if (clean.isBlank()) return
        val cv = ContentValues().apply {
            put("custom_name", newName.trim().take(40))
            put("updated_at_ms", System.currentTimeMillis())
        }
        db.writableDatabase.update("contacts", cv, "dest_hash = ?", arrayOf(clean))
        db.notifyChanged("contacts")
    }

    fun updateAnnouncedNameIfKnown(destHash: String, announcedName: String) {
        val clean = destHash.trim().lowercase()
        val cleanName = announcedName.trim().take(64)
        if (clean.isBlank() || cleanName.isBlank()) return
        val cv = ContentValues().apply { put("display_name", cleanName) }
        val updated = db.writableDatabase.update(
            "contacts",
            cv,
            "dest_hash = ? AND display_name != ?",
            arrayOf(clean, cleanName),
        )
        if (updated > 0) db.notifyChanged("contacts")
    }

    fun deleteContact(destHash: String) {
        val clean = destHash.trim().lowercase()
        db.writableDatabase.delete("contacts", "dest_hash = ?", arrayOf(clean))
        db.notifyChanged("contacts")
    }

    fun getGroup(groupId: String): GroupRow? {
        db.readableDatabase.rawQuery(
            """
            SELECT group_id, name, avatar_path, membership_state, invited_by_hash, created_at_ms, updated_at_ms
            FROM groups WHERE group_id = ?
            """.trimIndent(),
            arrayOf(groupId.trim().lowercase()),
        ).use { c ->
            return if (c.moveToFirst()) readGroup(c) else null
        }
    }

    fun listGroups(): List<GroupRow> {
        val out = ArrayList<GroupRow>()
        db.readableDatabase.rawQuery(
            """
            SELECT group_id, name, avatar_path, membership_state, invited_by_hash, created_at_ms, updated_at_ms
            FROM groups WHERE membership_state != 'LEFT'
            ORDER BY updated_at_ms DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) out.add(readGroup(c))
        }
        return out
    }

    fun upsertGroup(
        groupId: String,
        name: String,
        membershipState: GroupMembershipState,
        invitedByHash: String = "",
        avatarPath: String = "",
    ) {
        val cleanId = groupId.trim().lowercase()
        val now = System.currentTimeMillis()
        val existing = getGroup(cleanId)
        val cv = ContentValues().apply {
            put("group_id", cleanId)
            put("name", name.trim().ifBlank { existing?.name ?: "Group" })
            put("avatar_path", avatarPath.ifBlank { existing?.avatarPath.orEmpty() })
            put("membership_state", membershipState.code)
            put("invited_by_hash", invitedByHash.ifBlank { existing?.invitedByHash.orEmpty() })
            put("created_at_ms", existing?.createdAtMs ?: now)
            put("updated_at_ms", now)
        }
        db.writableDatabase.insertWithOnConflict("groups", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("groups")
    }

    fun upsertGroupMembers(groupId: String, members: List<GroupMemberRow>) {
        val cleanGroup = groupId.trim().lowercase()
        val writable = db.writableDatabase
        writable.beginTransaction()
        try {
            for (m in members) {
                val cv = ContentValues().apply {
                    put("group_id", cleanGroup)
                    put("member_dest_hash", m.memberDestHash.trim().lowercase())
                    put("display_name", m.displayName.trim())
                    put("public_key_hex", m.publicKeyHex.trim().lowercase())
                    put("active", if (m.active) 1 else 0)
                }
                writable.insertWithOnConflict("group_members", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
        db.notifyChanged("groups")
    }

    fun listGroupMembers(groupId: String, activeOnly: Boolean = true): List<GroupMemberRow> {
        val out = ArrayList<GroupMemberRow>()
        val sql = if (activeOnly) {
            "SELECT group_id, member_dest_hash, display_name, public_key_hex, active FROM group_members WHERE group_id = ? AND active = 1"
        } else {
            "SELECT group_id, member_dest_hash, display_name, public_key_hex, active FROM group_members WHERE group_id = ?"
        }
        db.readableDatabase.rawQuery(sql, arrayOf(groupId.trim().lowercase())).use { c ->
            while (c.moveToNext()) {
                out.add(
                    GroupMemberRow(
                        groupId = c.getString(0),
                        memberDestHash = c.getString(1),
                        displayName = c.getString(2),
                        publicKeyHex = c.getString(3),
                        active = c.getInt(4) == 1,
                    ),
                )
            }
        }
        return out
    }

    fun setGroupMemberInactive(groupId: String, memberDestHash: String) {
        val cv = ContentValues().apply { put("active", 0) }
        db.writableDatabase.update(
            "group_members",
            cv,
            "group_id = ? AND member_dest_hash = ?",
            arrayOf(groupId.trim().lowercase(), memberDestHash.trim().lowercase()),
        )
        db.notifyChanged("groups")
    }

    fun deleteGroup(groupId: String) {
        val clean = groupId.trim().lowercase()
        db.writableDatabase.delete("group_members", "group_id = ?", arrayOf(clean))
        db.writableDatabase.delete("groups", "group_id = ?", arrayOf(clean))
        db.notifyChanged("groups")
    }

    private fun readContact(c: android.database.Cursor): ContactRow {
        val baseName = c.getString(1)
        val custom = c.getString(10)
        return ContactRow(
            destHash = c.getString(0),
            displayName = custom.ifBlank { baseName },
            avatarPath = c.getString(2),
            identityHash = c.getString(3),
            publicKeyHex = c.getString(4),
            trustState = ContactTrustState.fromCode(c.getString(5)),
            verifiedAtMs = c.getLong(6),
            createdAtMs = c.getLong(7),
            updatedAtMs = c.getLong(8),
            supportsReadReceipts = c.getInt(9) == 1,
            announcedName = baseName,
            customName = custom,
            capabilitiesMask = c.getInt(11),
        )
    }

    private fun readGroup(c: android.database.Cursor): GroupRow = GroupRow(
        groupId = c.getString(0),
        name = c.getString(1),
        avatarPath = c.getString(2),
        membershipState = GroupMembershipState.fromCode(c.getString(3)),
        invitedByHash = c.getString(4),
        createdAtMs = c.getLong(5),
        updatedAtMs = c.getLong(6),
    )
}
