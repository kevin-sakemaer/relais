package fr.sakemaer.relais.desktop.data

import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedGroup
import fr.sakemaer.relais.shared.core.SharedGroupMember

class DesktopContactsGroupsDao(
    private val db: DesktopDatabase,
    private val vault: DesktopVault,
) {
    fun getContact(destHash: String): SharedContact? = db.withDb { conn ->
        val clean = destHash.trim().lowercase()
        conn.prepareStatement(
            "SELECT dest_hash, display_name, identity_hash, public_key_hex, trust_state, supports_read_receipts, custom_name, capabilities_mask FROM contacts WHERE dest_hash = ?",
        ).use { ps ->
            ps.setString(1, clean)
            ps.executeQuery().use { rs ->
                if (!rs.next()) null else rowToContact(rs)
            }
        }
    }

    fun findDestByIdentity(identityHash: String): String? = db.withDb { conn ->
        val clean = identityHash.trim().lowercase()
        conn.prepareStatement("SELECT dest_hash FROM contacts WHERE identity_hash = ? LIMIT 1").use { ps ->
            ps.setString(1, clean)
            ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    fun upsertContact(
        destHash: String,
        displayName: String,
        identityHash: String = "",
        publicKeyHex: String = "",
        trustState: String = "TRUSTED",
        customName: String = "",
    ) = db.withDb { conn ->
        val clean = destHash.trim().lowercase()
        val now = System.currentTimeMillis()
        val existing = getContact(clean)
        val effName = customName.ifBlank { existing?.customName.orEmpty() }.ifBlank { displayName.trim().ifBlank { clean.take(8) } }
        val effCustom = customName.ifBlank { existing?.customName.orEmpty() }
        val effAnnounced = displayName.trim().ifBlank { existing?.announcedName.orEmpty() }
        conn.prepareStatement(
            """
            INSERT INTO contacts(dest_hash, display_name, identity_hash, public_key_hex, trust_state, verified_at_ms, created_at_ms, updated_at_ms, supports_read_receipts, custom_name, capabilities_mask)
            VALUES(?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(dest_hash) DO UPDATE SET
                display_name = CASE WHEN contacts.custom_name <> '' THEN contacts.custom_name ELSE excluded.display_name END,
                identity_hash = CASE WHEN excluded.identity_hash <> '' THEN excluded.identity_hash ELSE contacts.identity_hash END,
                public_key_hex = CASE WHEN excluded.public_key_hex <> '' THEN excluded.public_key_hex ELSE contacts.public_key_hex END,
                trust_state = excluded.trust_state,
                updated_at_ms = excluded.updated_at_ms,
                custom_name = CASE WHEN excluded.custom_name <> '' THEN excluded.custom_name ELSE contacts.custom_name END
            """.trimIndent(),
        ).use { ps ->
            ps.setString(1, clean)
            ps.setString(2, effAnnounced.ifBlank { effName })
            ps.setString(3, identityHash.lowercase())
            ps.setString(4, publicKeyHex.lowercase())
            ps.setString(5, trustState)
            ps.setLong(6, if (trustState == "TRUSTED") now else 0L)
            ps.setLong(7, now)
            ps.setLong(8, now)
            ps.setInt(9, if (existing?.supportsReadReceipts == true) 1 else 0)
            ps.setString(10, effCustom)
            ps.setInt(11, existing?.capabilitiesMask ?: 0)
            ps.executeUpdate()
        }
    }

    fun setTrustState(destHash: String, trustState: String) = db.withDb { conn ->
        conn.prepareStatement("UPDATE contacts SET trust_state = ?, updated_at_ms = ? WHERE dest_hash = ?").use { ps ->
            ps.setString(1, trustState); ps.setLong(2, System.currentTimeMillis()); ps.setString(3, destHash.trim().lowercase())
            ps.executeUpdate()
        }
    }

    fun renameContact(destHash: String, newName: String) = db.withDb { conn ->
        val clean = destHash.trim().lowercase()
        val trimmed = newName.trim()
        conn.prepareStatement("UPDATE contacts SET custom_name = ?, display_name = ?, updated_at_ms = ? WHERE dest_hash = ?").use { ps ->
            ps.setString(1, trimmed); ps.setString(2, trimmed); ps.setLong(3, System.currentTimeMillis()); ps.setString(4, clean)
            ps.executeUpdate()
        }
    }

    fun updateCapabilities(destHash: String, mask: Int) = db.withDb { conn ->
        conn.prepareStatement("UPDATE contacts SET capabilities_mask = ?, supports_read_receipts = ? WHERE dest_hash = ?").use { ps ->
            ps.setInt(1, mask); ps.setInt(2, if ((mask and 1) != 0) 1 else 0); ps.setString(3, destHash.trim().lowercase())
            ps.executeUpdate()
        }
    }

    fun deleteContact(destHash: String) = db.withDb { conn ->
        conn.prepareStatement("DELETE FROM contacts WHERE dest_hash = ?").use { ps ->
            ps.setString(1, destHash.trim().lowercase()); ps.executeUpdate()
        }
    }

    fun listContactsByTrust(trustState: String): List<SharedContact> = db.withDb { conn ->
        val out = ArrayList<SharedContact>()
        conn.prepareStatement(
            "SELECT dest_hash, display_name, identity_hash, public_key_hex, trust_state, supports_read_receipts, custom_name, capabilities_mask FROM contacts WHERE trust_state = ? ORDER BY COALESCE(NULLIF(custom_name, ''), display_name) COLLATE NOCASE",
        ).use { ps ->
            ps.setString(1, trustState)
            ps.executeQuery().use { rs -> while (rs.next()) out += rowToContact(rs) }
        }
        out
    }

    fun upsertGroup(groupId: String, name: String, membershipState: String = "ACTIVE", invitedBy: String = "") = db.withDb { conn ->
        val now = System.currentTimeMillis()
        conn.prepareStatement(
            """
            INSERT INTO groups(group_id, name, membership_state, invited_by_hash, created_at_ms, updated_at_ms) VALUES(?,?,?,?,?,?)
            ON CONFLICT(group_id) DO UPDATE SET name = excluded.name, membership_state = excluded.membership_state, updated_at_ms = excluded.updated_at_ms
            """.trimIndent(),
        ).use { ps ->
            ps.setString(1, groupId.trim().lowercase()); ps.setString(2, name.trim())
            ps.setString(3, membershipState); ps.setString(4, invitedBy); ps.setLong(5, now); ps.setLong(6, now)
            ps.executeUpdate()
        }
    }

    fun addGroupMember(groupId: String, memberDest: String, name: String, pkHex: String = "") = db.withDb { conn ->
        conn.prepareStatement(
            "INSERT OR REPLACE INTO group_members(group_id, member_dest_hash, display_name, public_key_hex, active) VALUES(?,?,?,?,1)",
        ).use { ps ->
            ps.setString(1, groupId.trim().lowercase()); ps.setString(2, memberDest.trim().lowercase())
            ps.setString(3, name.trim()); ps.setString(4, pkHex.lowercase())
            ps.executeUpdate()
        }
    }

    fun deactivateGroupMember(groupId: String, memberDest: String) = db.withDb { conn ->
        conn.prepareStatement(
            "UPDATE group_members SET active = 0 WHERE group_id = ? AND member_dest_hash = ?",
        ).use { ps ->
            ps.setString(1, groupId.trim().lowercase()); ps.setString(2, memberDest.trim().lowercase())
            ps.executeUpdate()
        }
    }

    fun listGroups(state: String = "ACTIVE"): List<SharedGroup> = db.withDb { conn ->
        val out = ArrayList<SharedGroup>()
        conn.prepareStatement("SELECT group_id, name, membership_state, invited_by_hash FROM groups WHERE membership_state = ? ORDER BY updated_at_ms DESC").use { ps ->
            ps.setString(1, state)
            ps.executeQuery().use { rs -> while (rs.next()) out += SharedGroup(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)) }
        }
        out
    }

    fun getGroup(groupId: String): SharedGroup? = listGroups("ACTIVE").plus(listGroups("PENDING_INVITE"))
        .firstOrNull { it.groupId.equals(groupId, ignoreCase = true) }

    fun listGroupMembers(groupId: String): List<SharedGroupMember> = db.withDb { conn ->
        val out = ArrayList<SharedGroupMember>()
        conn.prepareStatement("SELECT group_id, member_dest_hash, display_name, public_key_hex FROM group_members WHERE group_id = ? AND active = 1").use { ps ->
            ps.setString(1, groupId.trim().lowercase())
            ps.executeQuery().use { rs -> while (rs.next()) out += SharedGroupMember(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)) }
        }
        out
    }

    fun leaveOrDeleteGroup(groupId: String) = db.withDb { conn ->
        val clean = groupId.trim().lowercase()
        conn.prepareStatement("DELETE FROM group_members WHERE group_id = ?").use { it.setString(1, clean); it.executeUpdate() }
        conn.prepareStatement("DELETE FROM groups WHERE group_id = ?").use { it.setString(1, clean); it.executeUpdate() }
    }

    fun insertTelemetrySample(sampleId: String, senderDestHash: String, metadataJson: String, timestampMs: Long) = db.withDb { conn ->
        conn.prepareStatement("INSERT OR REPLACE INTO contact_telemetry_samples(sample_id, sender_dest_hash, enc_metadata_json, timestamp_ms) VALUES(?,?,?,?)").use { ps ->
            ps.setString(1, sampleId); ps.setString(2, senderDestHash.trim().lowercase())
            ps.setString(3, vault.encryptString(metadataJson)); ps.setLong(4, timestampMs)
            ps.executeUpdate()
        }
    }

    fun listRecentTelemetryJson(senderDestHash: String, limit: Int = 200, sinceMs: Long = 0L): List<Pair<Long, String>> = db.withDb { conn ->
        val out = ArrayList<Pair<Long, String>>()
        val sql = if (sinceMs > 0L) {
            "SELECT timestamp_ms, enc_metadata_json FROM contact_telemetry_samples WHERE sender_dest_hash = ? AND timestamp_ms >= ? ORDER BY timestamp_ms DESC LIMIT ?"
        } else {
            "SELECT timestamp_ms, enc_metadata_json FROM contact_telemetry_samples WHERE sender_dest_hash = ? ORDER BY timestamp_ms DESC LIMIT ?"
        }
        conn.prepareStatement(sql).use { ps ->
            ps.setString(1, senderDestHash.trim().lowercase())
            if (sinceMs > 0L) {
                ps.setLong(2, sinceMs); ps.setInt(3, limit)
            } else {
                ps.setInt(2, limit)
            }
            ps.executeQuery().use { rs ->
                while (rs.next()) out += rs.getLong(1) to vault.decryptString(rs.getString(2))
            }
        }
        out.reverse()
        out
    }

    private fun rowToContact(rs: java.sql.ResultSet): SharedContact {
        val trust = rs.getString(5)
        val announced = rs.getString(2)
        val custom = rs.getString(7)
        return SharedContact(
            destHash = rs.getString(1),
            displayName = custom.ifBlank { announced }.ifBlank { rs.getString(1).take(8) },
            identityHash = rs.getString(3),
            publicKeyHex = rs.getString(4),
            isBlocked = trust == "BLOCKED",
            isTrusted = trust == "TRUSTED",
            announcedName = announced,
            customName = custom,
            supportsReadReceipts = rs.getInt(6) != 0,
            capabilitiesMask = rs.getInt(8),
        )
    }
}
