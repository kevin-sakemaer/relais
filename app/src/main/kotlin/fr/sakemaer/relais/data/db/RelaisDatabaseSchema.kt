package fr.sakemaer.relais.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import fr.sakemaer.relais.reticulum.interfaces.KnownReticulumTcpServers

internal object RelaisDatabaseSchema {

    const val DB_VERSION = 10

    fun createSchema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS local_identity (
                id INTEGER PRIMARY KEY CHECK(id = 1),
                display_name TEXT NOT NULL,
                avatar_path TEXT NOT NULL DEFAULT '',
                identity_hash TEXT NOT NULL,
                lxmf_dest_hash TEXT NOT NULL,
                public_key_hex TEXT NOT NULL,
                enc_priv_key TEXT NOT NULL,
                onboarding_done INTEGER NOT NULL DEFAULT 0,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS contacts (
                dest_hash TEXT PRIMARY KEY,
                display_name TEXT NOT NULL,
                avatar_path TEXT NOT NULL DEFAULT '',
                identity_hash TEXT NOT NULL DEFAULT '',
                public_key_hex TEXT NOT NULL DEFAULT '',
                trust_state TEXT NOT NULL,
                verified_at_ms INTEGER NOT NULL DEFAULT 0,
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                supports_read_receipts INTEGER NOT NULL DEFAULT 0,
                custom_name TEXT NOT NULL DEFAULT '',
                capabilities_mask INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS groups (
                group_id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                avatar_path TEXT NOT NULL DEFAULT '',
                membership_state TEXT NOT NULL,
                invited_by_hash TEXT NOT NULL DEFAULT '',
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS group_members (
                group_id TEXT NOT NULL,
                member_dest_hash TEXT NOT NULL,
                display_name TEXT NOT NULL DEFAULT '',
                public_key_hex TEXT NOT NULL DEFAULT '',
                active INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY(group_id, member_dest_hash)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS messages (
                message_hash TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL,
                conversation_type TEXT NOT NULL,
                sender_dest_hash TEXT NOT NULL,
                outgoing INTEGER NOT NULL,
                enc_body TEXT NOT NULL DEFAULT '',
                message_kind TEXT NOT NULL,
                delivery_state TEXT NOT NULL,
                attachment_path TEXT NOT NULL DEFAULT '',
                attachment_mime TEXT NOT NULL DEFAULT '',
                attachment_name TEXT NOT NULL DEFAULT '',
                attachment_size_bytes INTEGER NOT NULL DEFAULT 0,
                media_duration_ms INTEGER NOT NULL DEFAULT 0,
                enc_metadata_json TEXT NOT NULL DEFAULT '',
                reply_to_hash TEXT NOT NULL DEFAULT '',
                enc_reply_quote TEXT NOT NULL DEFAULT '',
                timestamp_ms INTEGER NOT NULL,
                read_at_ms INTEGER NOT NULL DEFAULT 0,
                delivered_at_ms INTEGER NOT NULL DEFAULT 0,
                peer_read_at_ms INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_relais_msg_conv ON messages(conversation_id, timestamp_ms)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS message_wire_hashes (
                wire_hash TEXT PRIMARY KEY,
                message_hash TEXT NOT NULL,
                recipient_dest_hash TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_relais_wire_msg ON message_wire_hashes(message_hash)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pending_outbound_queue (
                queue_id TEXT PRIMARY KEY,
                message_hash TEXT NOT NULL,
                target_dest_hash TEXT NOT NULL,
                group_id TEXT NOT NULL DEFAULT '',
                reason TEXT NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0,
                next_retry_ms INTEGER NOT NULL,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_relais_queue_target ON pending_outbound_queue(target_dest_hash, next_retry_ms)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS message_reactions (
                target_hash TEXT NOT NULL,
                conversation_id TEXT NOT NULL,
                sender_hash TEXT NOT NULL,
                emoji TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                PRIMARY KEY(target_hash, sender_hash, emoji)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_relais_rxn_conv ON message_reactions(conversation_id, target_hash)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS live_location_sessions (
                conversation_id TEXT PRIMARY KEY,
                conversation_type TEXT NOT NULL,
                started_at_ms INTEGER NOT NULL,
                expires_at_ms INTEGER,
                last_sent_ms INTEGER NOT NULL DEFAULT 0,
                active INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS call_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                peer_dest_hash TEXT NOT NULL DEFAULT '',
                peer_identity_hash TEXT NOT NULL DEFAULT '',
                contact_label TEXT NOT NULL DEFAULT '',
                direction TEXT NOT NULL,
                started_at_ms INTEGER NOT NULL,
                duration_sec INTEGER NOT NULL DEFAULT 0,
                status_reason TEXT NOT NULL DEFAULT '',
                is_read INTEGER NOT NULL DEFAULT 1,
                has_video INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_relais_calls_ts ON call_history(started_at_ms DESC, id DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS interfaces (
                id TEXT PRIMARY KEY,
                type TEXT NOT NULL,
                name TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                host TEXT NOT NULL DEFAULT '',
                port INTEGER NOT NULL DEFAULT 4242,
                group_id TEXT NOT NULL DEFAULT 'reticulum',
                bt_address TEXT NOT NULL DEFAULT '',
                freq_hz INTEGER NOT NULL DEFAULT 868000000,
                bandwidth_hz INTEGER NOT NULL DEFAULT 125000,
                tx_power INTEGER NOT NULL DEFAULT 14,
                sf INTEGER NOT NULL DEFAULT 8,
                cr INTEGER NOT NULL DEFAULT 5,
                ifac_netname TEXT NOT NULL DEFAULT '',
                enc_ifac_passphrase TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS announces (
                dest_hash TEXT PRIMARY KEY,
                identity_hash TEXT NOT NULL,
                public_key_hex TEXT NOT NULL,
                display_name TEXT NOT NULL,
                aspect TEXT NOT NULL,
                hops INTEGER NOT NULL DEFAULT 0,
                via_interface TEXT NOT NULL DEFAULT '',
                last_seen_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_relais_ann_seen ON announces(last_seen_ms DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS nomad_bookmarks (
                node_hash TEXT NOT NULL,
                path TEXT NOT NULL,
                title TEXT NOT NULL,
                added_at_ms INTEGER NOT NULL,
                PRIMARY KEY(node_hash, path)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS nomad_cache (
                node_hash TEXT NOT NULL,
                path TEXT NOT NULL,
                enc_markup TEXT NOT NULL,
                fetched_at_ms INTEGER NOT NULL,
                PRIMARY KEY(node_hash, path)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS settings (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS conversation_prefs (
                conversation_id TEXT PRIMARY KEY,
                archived INTEGER NOT NULL DEFAULT 0,
                pinned INTEGER NOT NULL DEFAULT 0,
                muted INTEGER NOT NULL DEFAULT 0,
                updated_at_ms INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS contact_telemetry_samples (
                sample_id TEXT PRIMARY KEY,
                sender_dest_hash TEXT NOT NULL,
                enc_metadata_json TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_relais_tel_sender_ts ON contact_telemetry_samples(sender_dest_hash, timestamp_ms DESC)")
    }

    fun seedDefaults(db: SQLiteDatabase) {
        val defaults = listOf(
            InterfaceConfigRow("auto_lan", "AUTO_LAN", "Wi-Fi local (AutoInterface)", enabled = true),
            InterfaceConfigRow("ble_mesh", "BLE_MESH", "Bluetooth Mesh (Proximité)", enabled = false),
            InterfaceConfigRow("rnode_usb", "RNODE_USB", "LoRa RNode (USB-OTG)", enabled = false),
            InterfaceConfigRow("rnode_bt", "RNODE_BT", "LoRa RNode (Bluetooth)", enabled = false),
        )
        for (row in defaults) {
            db.insertWithOnConflict("interfaces", null, interfaceCv(row), SQLiteDatabase.CONFLICT_IGNORE)
        }
        for (preset in KnownReticulumTcpServers.defaultSeededServers()) {
            val row = InterfaceConfigRow(
                id = preset.id,
                type = "TCP_CLIENT",
                name = preset.name,
                enabled = preset.defaultEnabled,
                host = preset.host,
                port = preset.port,
            )
            db.insertWithOnConflict("interfaces", null, interfaceCv(row), SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    fun interfaceCv(
        row: InterfaceConfigRow,
        encryptedIfacPassphrase: String = row.ifacPassphrase,
    ): ContentValues = ContentValues().apply {
        put("id", row.id)
        put("type", row.type)
        put("name", row.name)
        put("enabled", if (row.enabled) 1 else 0)
        put("host", row.host)
        put("port", row.port)
        put("group_id", row.groupId)
        put("bt_address", row.btAddress)
        put("freq_hz", row.freqHz)
        put("bandwidth_hz", row.bandwidthHz)
        put("tx_power", row.txPowerDbm)
        put("sf", row.spreadingFactor)
        put("cr", row.codingRate)
        put("ifac_netname", row.ifacNetName.trim())
        put("enc_ifac_passphrase", encryptedIfacPassphrase)
    }

    fun migrate(db: SQLiteDatabase, oldVersion: Int, vault: RelaisVault? = null) {
        if (oldVersion < 2) {
            runCatching {
                db.execSQL("ALTER TABLE messages ADD COLUMN delivered_at_ms INTEGER NOT NULL DEFAULT 0")
            }
        }
        if (oldVersion < 3) {
            runCatching {
                db.execSQL("ALTER TABLE messages ADD COLUMN peer_read_at_ms INTEGER NOT NULL DEFAULT 0")
            }
            runCatching {
                db.execSQL("ALTER TABLE contacts ADD COLUMN supports_read_receipts INTEGER NOT NULL DEFAULT 0")
            }
        }
        if (oldVersion < 5) {
            runCatching {
                db.execSQL("ALTER TABLE contacts ADD COLUMN custom_name TEXT NOT NULL DEFAULT ''")
            }
        }
        if (oldVersion < 6) {
            runCatching {
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO contact_telemetry_samples(sample_id, sender_dest_hash, enc_metadata_json, timestamp_ms)
                    SELECT message_hash, sender_dest_hash, enc_metadata_json, timestamp_ms
                    FROM messages
                    WHERE outgoing = 0 AND message_kind = 'LOCATION' AND enc_metadata_json != ''
                    """.trimIndent(),
                )
            }
            if (vault != null) {
                runCatching {
                    val toConvert = ArrayList<String>()
                    val toDelete = ArrayList<String>()
                    db.rawQuery(
                        "SELECT message_hash, enc_body, enc_metadata_json FROM messages WHERE outgoing = 0 AND message_kind = 'LOCATION'",
                        null,
                    ).use { c ->
                        while (c.moveToNext()) {
                            val hash = c.getString(0)
                            val body = vault.decryptText(c.getString(1)) ?: ""
                            val meta = vault.decryptText(c.getString(2)) ?: ""
                            if (body.isNotBlank() && !body.trim().equals("LIVE", ignoreCase = true)) {
                                toConvert += hash
                            } else if (body.isBlank() && meta.contains("\"live\":true")) {
                                toDelete += hash
                            }
                        }
                    }
                    for (hash in toConvert) {
                        db.execSQL(
                            "UPDATE messages SET message_kind = 'TEXT', enc_metadata_json = '' WHERE message_hash = ?",
                            arrayOf(hash),
                        )
                    }
                    for (hash in toDelete) {
                        db.execSQL("DELETE FROM messages WHERE message_hash = ?", arrayOf(hash))
                    }
                }
            }
        }
        if (oldVersion < 7) {
            runCatching {
                db.execSQL("ALTER TABLE interfaces ADD COLUMN ifac_netname TEXT NOT NULL DEFAULT ''")
            }
            runCatching {
                db.execSQL("ALTER TABLE interfaces ADD COLUMN enc_ifac_passphrase TEXT NOT NULL DEFAULT ''")
            }
        }
        if (oldVersion < 8) {
            runCatching {
                db.execSQL("ALTER TABLE contacts ADD COLUMN capabilities_mask INTEGER NOT NULL DEFAULT 0")
            }
            runCatching {
                db.execSQL("UPDATE contacts SET capabilities_mask = 1 WHERE supports_read_receipts = 1 AND capabilities_mask = 0")
            }
        }
        if (oldVersion < 9) {
            runCatching {
                db.execSQL(
                    """
                    UPDATE messages
                    SET delivery_state = 'DELIVERED',
                        delivered_at_ms = CASE WHEN delivered_at_ms > 0 THEN delivered_at_ms ELSE timestamp_ms END,
                        peer_read_at_ms = CASE WHEN peer_read_at_ms > 0 THEN peer_read_at_ms ELSE timestamp_ms END
                    WHERE conversation_id = 'relais_self_notes' AND outgoing = 1 AND peer_read_at_ms = 0
                    """.trimIndent(),
                )
            }
        }
        if (oldVersion < 10) {
            runCatching { db.execSQL("ALTER TABLE call_history ADD COLUMN has_video INTEGER NOT NULL DEFAULT 0") }
        }
    }
}
