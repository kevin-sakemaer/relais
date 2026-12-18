package fr.sakemaer.relais.desktop.data

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.PropagationNodeSelectionPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.shared.core.SharedAnnounce
import fr.sakemaer.relais.shared.core.SharedAppSettings
import fr.sakemaer.relais.shared.core.SharedCallRecord
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedNomadBookmark
import fr.sakemaer.relais.shared.core.SharedPrivacySettings

data class LocalIdentityRecord(
    val displayName: String,
    val identityHashHex: String,
    val lxmfDestHex: String,
    val publicKeyHex: String,
    val privateKeyHex: String,
    val onboardingDone: Boolean,
)

class DesktopIdentityNetworkDao(
    private val db: DesktopDatabase,
    private val vault: DesktopVault,
) {
    fun getLocalIdentityRow(): LocalIdentityRecord? = db.withDb { conn ->
        conn.prepareStatement(
            "SELECT display_name, identity_hash, lxmf_dest_hash, public_key_hex, enc_priv_key, onboarding_done FROM local_identity WHERE id = 1",
        ).use { ps ->
            ps.executeQuery().use { rs ->
                if (!rs.next()) null else LocalIdentityRecord(
                    displayName = rs.getString(1),
                    identityHashHex = rs.getString(2),
                    lxmfDestHex = rs.getString(3),
                    publicKeyHex = rs.getString(4),
                    privateKeyHex = vault.decryptString(rs.getString(5)),
                    onboardingDone = rs.getInt(6) != 0,
                )
            }
        }
    }

    fun resolveOrCreateIdentity(displayName: String, onboardingDone: Boolean = true): RnsIdentity {
        getLocalIdentityRow()?.let { existing ->
            val clean = existing.privateKeyHex
            if (clean.length == 128) {
                if (existing.displayName != displayName || existing.onboardingDone != onboardingDone) {
                    updateDisplayNameAndOnboarding(displayName, onboardingDone)
                }
                return RnsIdentity.fromPrivateKey(RelaisCryptoPrimitives.hexToBytes(clean))
            }
        }
        val fresh = RnsIdentity.generate()
        val destHex = RelaisCryptoPrimitives.toHexLower(RnsDestination.destinationHash(fresh, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY))
        val privHex = RelaisCryptoPrimitives.toHexLower(fresh.getPrivateKeyBytes())
        val pubHex = RelaisCryptoPrimitives.toHexLower(fresh.publicKey)
        db.withDb { conn ->
            conn.prepareStatement(
                "INSERT OR REPLACE INTO local_identity(id, display_name, identity_hash, lxmf_dest_hash, public_key_hex, enc_priv_key, onboarding_done, created_at_ms) VALUES(1,?,?,?,?,?,?,?)",
            ).use { ps ->
                ps.setString(1, displayName.trim())
                ps.setString(2, fresh.hexHash)
                ps.setString(3, destHex)
                ps.setString(4, pubHex)
                ps.setString(5, vault.encryptString(privHex))
                ps.setInt(6, if (onboardingDone) 1 else 0)
                ps.setLong(7, System.currentTimeMillis())
                ps.executeUpdate()
            }
        }
        return fresh
    }

    fun restoreIdentity(displayName: String, privateKeyHex: String) {
        val id = RnsIdentity.fromPrivateKey(RelaisCryptoPrimitives.hexToBytes(privateKeyHex))
        val destHex = RelaisCryptoPrimitives.toHexLower(RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY))
        db.withDb { conn ->
            conn.prepareStatement(
                "INSERT OR REPLACE INTO local_identity(id, display_name, identity_hash, lxmf_dest_hash, public_key_hex, enc_priv_key, onboarding_done, created_at_ms) VALUES(1,?,?,?,?,?,1,?)",
            ).use { ps ->
                ps.setString(1, displayName.trim().ifBlank { "Relais" })
                ps.setString(2, id.hexHash)
                ps.setString(3, destHex)
                ps.setString(4, RelaisCryptoPrimitives.toHexLower(id.publicKey))
                ps.setString(5, vault.encryptString(privateKeyHex.trim().lowercase()))
                ps.setLong(6, System.currentTimeMillis())
                ps.executeUpdate()
            }
        }
    }

    fun updateDisplayNameAndOnboarding(name: String, done: Boolean = true) = db.withDb { conn ->
        conn.prepareStatement("UPDATE local_identity SET display_name = ?, onboarding_done = ? WHERE id = 1").use { ps ->
            ps.setString(1, name.trim())
            ps.setInt(2, if (done) 1 else 0)
            ps.executeUpdate()
        }
    }

    fun getSetting(key: String): String? = db.withDb { conn ->
        conn.prepareStatement("SELECT v FROM settings WHERE k = ?").use { ps ->
            ps.setString(1, key)
            ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    fun putSetting(key: String, value: String) = db.withDb { conn ->
        conn.prepareStatement("INSERT OR REPLACE INTO settings(k, v) VALUES(?, ?)").use { ps ->
            ps.setString(1, key); ps.setString(2, value); ps.executeUpdate()
        }
    }

    fun loadAppSettings(): SharedAppSettings {
        val row = getLocalIdentityRow()
        val theme = getSetting("theme_mode") ?: "system"
        val profile = LxstCallProfile.fromId(getSetting("default_call_profile")?.toIntOrNull() ?: LxstCallProfile.DEFAULT.id) ?: LxstCallProfile.DEFAULT
        return SharedAppSettings(
            displayName = row?.displayName.orEmpty(),
            themeModeCode = theme,
            defaultCallProfile = profile,
            mediaQualityMode = MediaQualityMode.fromCode(getSetting(MediaQualityPolicy.SETTING_KEY)),
            propagationMode = PropagationNodeSelectionPolicy.normalizeMode(getSetting("propagation_mode")),
            selectedPropagationNodeHex = getSetting("selected_propagation_node").orEmpty(),
            privacy = SharedPrivacySettings(
                allowUnknownMessages = getSetting("allow_unknown_messages") == "1",
                allowUnknownCalls = getSetting("allow_unknown_calls") == "1",
                typingIndicatorsEnabled = getSetting("typing_indicators_enabled") != "0",
            ),
        )
    }

    fun getInterfaces(): List<SharedInterfaceConfig> = db.withDb { conn ->
        val out = ArrayList<SharedInterfaceConfig>()
        conn.createStatement().use { st ->
            st.executeQuery("SELECT id, type, name, enabled, host, port, group_id, ifac_netname, enc_ifac_passphrase FROM interfaces ORDER BY type, name").use { rs ->
                while (rs.next()) {
                    out += SharedInterfaceConfig(
                        id = rs.getString(1), type = rs.getString(2), name = rs.getString(3),
                        enabled = rs.getInt(4) != 0, host = rs.getString(5), port = rs.getInt(6),
                        groupId = rs.getString(7), ifacNetName = rs.getString(8),
                        ifacPassphrase = vault.decryptString(rs.getString(9)),
                    )
                }
            }
        }
        out
    }

    fun setInterfaceEnabled(id: String, enabled: Boolean) = db.withDb { conn ->
        conn.prepareStatement("UPDATE interfaces SET enabled = ? WHERE id = ?").use { ps ->
            ps.setInt(1, if (enabled) 1 else 0); ps.setString(2, id); ps.executeUpdate()
        }
    }

    fun setMediaQualityMode(mode: MediaQualityMode) = putSetting(MediaQualityPolicy.SETTING_KEY, mode.code)

    fun disableAllLoraInterfaces() {
        for (iface in getInterfaces()) {
            if (iface.enabled && MediaQualityPolicy.isLoraInterfaceType(iface.type, iface.id)) {
                setInterfaceEnabled(iface.id, false)
            }
        }
    }

    fun upsertTcpInterface(id: String, name: String, host: String, port: Int, ifacNet: String, ifacPass: String) = db.withDb { conn ->
        val cleanHost = host.trim()
        val cleanName = name.trim().ifBlank { cleanHost }
        val cleanPort = port.coerceIn(1, 65535)
        conn.prepareStatement(
            """
            INSERT INTO interfaces(id, type, name, enabled, host, port, group_id, ifac_netname, enc_ifac_passphrase)
            VALUES(?, 'TCP_CLIENT', ?, 1, ?, ?, 'reticulum', ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                name = excluded.name,
                host = excluded.host,
                port = excluded.port,
                ifac_netname = excluded.ifac_netname,
                enc_ifac_passphrase = excluded.enc_ifac_passphrase
            """.trimIndent(),
        ).use { ps ->
            ps.setString(1, id); ps.setString(2, cleanName); ps.setString(3, cleanHost); ps.setInt(4, cleanPort)
            ps.setString(5, ifacNet.trim()); ps.setString(6, vault.encryptString(ifacPass.trim()))
            ps.executeUpdate()
        }
    }

    fun deleteInterface(id: String) = db.withDb { conn ->
        conn.prepareStatement("DELETE FROM interfaces WHERE id = ? AND type = 'TCP_CLIENT'").use { ps ->
            ps.setString(1, id); ps.executeUpdate()
        }
    }

    fun upsertAnnounce(ann: SharedAnnounce) = db.withDb { conn ->
        conn.prepareStatement(
            "INSERT OR REPLACE INTO announces(dest_hash, identity_hash, public_key_hex, display_name, aspect, hops, via_interface, last_seen_ms) VALUES(?,?,?,?,?,?,?,?)",
        ).use { ps ->
            ps.setString(1, ann.destHash.lowercase()); ps.setString(2, ann.identityHash.lowercase())
            ps.setString(3, ann.publicKeyHex.lowercase()); ps.setString(4, ann.displayName)
            ps.setString(5, ann.aspect); ps.setInt(6, ann.hops); ps.setString(7, ann.viaInterface); ps.setLong(8, ann.lastSeenMs)
            ps.executeUpdate()
        }
    }

    fun updateAnnounceRoute(destHash: String, hops: Int, viaInterface: String, lastSeenMs: Long) = db.withDb { conn ->
        conn.prepareStatement("UPDATE announces SET hops = ?, via_interface = ?, last_seen_ms = ? WHERE dest_hash = ?").use { ps ->
            ps.setInt(1, hops); ps.setString(2, viaInterface); ps.setLong(3, lastSeenMs); ps.setString(4, destHash.trim().lowercase())
            ps.executeUpdate()
        }
    }

    fun listAnnounces(limit: Int = 200): List<SharedAnnounce> = db.withDb { conn ->
        val out = ArrayList<SharedAnnounce>()
        conn.prepareStatement("SELECT dest_hash, identity_hash, public_key_hex, display_name, aspect, hops, via_interface, last_seen_ms FROM announces ORDER BY last_seen_ms DESC LIMIT ?").use { ps ->
            ps.setInt(1, limit)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    out += SharedAnnounce(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6), rs.getString(7), rs.getLong(8))
                }
            }
        }
        out
    }

    fun findAnnounce(destHash: String): SharedAnnounce? = db.withDb { conn ->
        conn.prepareStatement("SELECT dest_hash, identity_hash, public_key_hex, display_name, aspect, hops, via_interface, last_seen_ms FROM announces WHERE dest_hash = ? LIMIT 1").use { ps ->
            ps.setString(1, destHash.trim().lowercase())
            ps.executeQuery().use { rs ->
                if (rs.next()) SharedAnnounce(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6), rs.getString(7), rs.getLong(8)) else null
            }
        }
    }

    fun listAnnouncesByAspect(aspect: String, limit: Int = 200): List<SharedAnnounce> = db.withDb { conn ->
        val out = ArrayList<SharedAnnounce>()
        conn.prepareStatement("SELECT dest_hash, identity_hash, public_key_hex, display_name, aspect, hops, via_interface, last_seen_ms FROM announces WHERE aspect = ? ORDER BY hops ASC, last_seen_ms DESC LIMIT ?").use { ps ->
            ps.setString(1, aspect)
            ps.setInt(2, limit)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    out += SharedAnnounce(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6), rs.getString(7), rs.getLong(8))
                }
            }
        }
        out
    }

    fun insertCall(peerDest: String, peerId: String, label: String, direction: String, startedAtMs: Long, durationSec: Int, reason: String, isRead: Boolean, hasVideo: Boolean = false) = db.withDb { conn ->
        conn.prepareStatement("INSERT INTO call_history(peer_dest_hash, peer_identity_hash, contact_label, direction, started_at_ms, duration_sec, status_reason, is_read, has_video) VALUES(?,?,?,?,?,?,?,?,?)").use { ps ->
            ps.setString(1, peerDest); ps.setString(2, peerId); ps.setString(3, label)
            ps.setString(4, direction); ps.setLong(5, startedAtMs); ps.setInt(6, durationSec)
            ps.setString(7, reason); ps.setInt(8, if (isRead) 1 else 0); ps.setInt(9, if (hasVideo) 1 else 0)
            ps.executeUpdate()
        }
    }

    fun listCalls(limit: Int = 200): List<SharedCallRecord> = db.withDb { conn ->
        val out = ArrayList<SharedCallRecord>()
        conn.prepareStatement("SELECT id, peer_dest_hash, peer_identity_hash, contact_label, direction, started_at_ms, duration_sec, status_reason, is_read, has_video FROM call_history ORDER BY started_at_ms DESC, id DESC LIMIT ?").use { ps ->
            ps.setInt(1, limit)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    out += SharedCallRecord(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6), rs.getInt(7), rs.getString(8), rs.getInt(9) != 0, rs.getInt(10) != 0)
                }
            }
        }
        out
    }

    fun countUnreadMissedCalls(): Int = db.withDb { conn ->
        conn.createStatement().use { st ->
            st.executeQuery("SELECT COUNT(*) FROM call_history WHERE direction = 'MISSED' AND is_read = 0").use { rs -> if (rs.next()) rs.getInt(1) else 0 }
        }
    }

    fun markCallsRead() = db.withDb { conn ->
        conn.createStatement().use { it.executeUpdate("UPDATE call_history SET is_read = 1 WHERE is_read = 0") }
    }

    fun listNomadBookmarks(): List<SharedNomadBookmark> = db.withDb { conn ->
        val out = ArrayList<SharedNomadBookmark>()
        conn.createStatement().use { st ->
            st.executeQuery("SELECT node_hash, path, title FROM nomad_bookmarks ORDER BY added_at_ms DESC").use { rs ->
                while (rs.next()) out += SharedNomadBookmark(rs.getString(1), rs.getString(2), rs.getString(3))
            }
        }
        out
    }
}
