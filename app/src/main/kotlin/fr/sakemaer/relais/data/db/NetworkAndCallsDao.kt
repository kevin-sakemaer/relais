package fr.sakemaer.relais.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

class NetworkAndCallsDao(private val db: RelaisDatabase) {

    fun listInterfaces(): List<InterfaceConfigRow> {
        val out = ArrayList<InterfaceConfigRow>()
        db.readableDatabase.rawQuery(
            """
            SELECT id, type, name, enabled, host, port, group_id, bt_address, freq_hz, bandwidth_hz, tx_power, sf, cr,
                   ifac_netname, enc_ifac_passphrase
            FROM interfaces ORDER BY type ASC, name ASC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val encIfacPass = c.getString(14)
                val clearIfacPass = if (encIfacPass.isNotEmpty()) db.vault.decryptText(encIfacPass) ?: "" else ""
                out.add(
                    InterfaceConfigRow(
                        id = c.getString(0),
                        type = c.getString(1),
                        name = c.getString(2),
                        enabled = c.getInt(3) == 1,
                        host = c.getString(4),
                        port = c.getInt(5),
                        groupId = c.getString(6),
                        btAddress = c.getString(7),
                        freqHz = c.getLong(8),
                        bandwidthHz = c.getLong(9),
                        txPowerDbm = c.getInt(10),
                        spreadingFactor = c.getInt(11),
                        codingRate = c.getInt(12),
                        ifacNetName = c.getString(13),
                        ifacPassphrase = clearIfacPass,
                    ),
                )
            }
        }
        return out
    }

    fun upsertInterface(row: InterfaceConfigRow) {
        val cleanPass = row.ifacPassphrase.trim()
        val encPass = if (cleanPass.isNotEmpty()) db.vault.encryptText(cleanPass) ?: cleanPass else ""
        db.writableDatabase.insertWithOnConflict(
            "interfaces",
            null,
            RelaisDatabaseSchema.interfaceCv(row, encPass),
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        db.notifyChanged("interfaces")
    }

    fun deleteInterface(id: String) {
        db.writableDatabase.delete("interfaces", "id = ?", arrayOf(id))
        db.notifyChanged("interfaces")
    }

    fun upsertAnnounce(row: AnnounceRow) {
        val cv = ContentValues().apply {
            put("dest_hash", row.destHash.trim().lowercase())
            put("identity_hash", row.identityHash.trim().lowercase())
            put("public_key_hex", row.publicKeyHex.trim().lowercase())
            put("display_name", row.displayName.trim())
            put("aspect", row.aspect)
            put("hops", row.hops)
            put("via_interface", row.viaInterface)
            put("last_seen_ms", row.lastSeenMs)
        }
        db.writableDatabase.insertWithOnConflict("announces", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("announces")
    }

    fun updateAnnounceRoute(destHash: String, hops: Int, viaInterface: String, lastSeenMs: Long) {
        val cv = ContentValues().apply {
            put("hops", hops)
            put("via_interface", viaInterface)
            put("last_seen_ms", lastSeenMs)
        }
        val updated = db.writableDatabase.update("announces", cv, "dest_hash = ?", arrayOf(destHash.trim().lowercase()))
        if (updated > 0) db.notifyChanged("announces")
    }

    fun findAnnounce(destHash: String): AnnounceRow? {
        db.readableDatabase.rawQuery(
            "SELECT dest_hash, identity_hash, public_key_hex, display_name, aspect, hops, via_interface, last_seen_ms FROM announces WHERE dest_hash = ?",
            arrayOf(destHash.trim().lowercase()),
        ).use { c ->
            return if (c.moveToFirst()) readAnnounce(c) else null
        }
    }

    fun listAnnounces(limit: Int = 200): List<AnnounceRow> {
        val out = ArrayList<AnnounceRow>()
        db.readableDatabase.rawQuery(
            "SELECT dest_hash, identity_hash, public_key_hex, display_name, aspect, hops, via_interface, last_seen_ms FROM announces ORDER BY last_seen_ms DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c -> while (c.moveToNext()) out.add(readAnnounce(c)) }
        return out
    }

    fun listAnnouncesByAspect(aspect: String, limit: Int = 200): List<AnnounceRow> {
        val out = ArrayList<AnnounceRow>()
        db.readableDatabase.rawQuery(
            "SELECT dest_hash, identity_hash, public_key_hex, display_name, aspect, hops, via_interface, last_seen_ms FROM announces WHERE aspect = ? ORDER BY hops ASC, last_seen_ms DESC LIMIT ?",
            arrayOf(aspect, limit.toString()),
        ).use { c -> while (c.moveToNext()) out.add(readAnnounce(c)) }
        return out
    }

    fun insertCallHistory(row: CallHistoryRow) {
        val cv = ContentValues().apply {
            put("peer_dest_hash", row.peerDestHash.trim().lowercase())
            put("peer_identity_hash", row.peerIdentityHash.trim().lowercase())
            put("contact_label", row.contactLabel)
            put("direction", row.direction)
            put("started_at_ms", row.startedAtMs)
            put("duration_sec", row.durationSec)
            put("status_reason", row.statusReason)
            put("is_read", if (row.isRead) 1 else 0)
            put("has_video", if (row.hasVideo) 1 else 0)
        }
        db.writableDatabase.insert("call_history", null, cv)
        db.notifyChanged("calls")
    }

    fun listCallHistory(limit: Int = 100): List<CallHistoryRow> {
        val out = ArrayList<CallHistoryRow>()
        db.readableDatabase.rawQuery(
            "SELECT id, peer_dest_hash, peer_identity_hash, contact_label, direction, started_at_ms, duration_sec, status_reason, is_read, has_video FROM call_history ORDER BY started_at_ms DESC, id DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    CallHistoryRow(
                        id = c.getLong(0),
                        peerDestHash = c.getString(1),
                        peerIdentityHash = c.getString(2),
                        contactLabel = c.getString(3),
                        direction = c.getString(4),
                        startedAtMs = c.getLong(5),
                        durationSec = c.getInt(6),
                        statusReason = c.getString(7),
                        isRead = c.getInt(8) == 1,
                        hasVideo = c.getInt(9) == 1,
                    ),
                )
            }
        }
        return out
    }

    fun unreadMissedCallCount(): Int {
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM call_history WHERE direction = 'MISSED' AND is_read = 0",
            null,
        ).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun markMissedCallsRead() {
        val cv = ContentValues().apply { put("is_read", 1) }
        db.writableDatabase.update("call_history", cv, "is_read = 0", null)
        db.notifyChanged("calls")
    }

    fun deleteCallEntry(id: Long) {
        db.writableDatabase.delete("call_history", "id = ?", arrayOf(id.toString()))
        db.notifyChanged("calls")
    }

    fun clearCallHistory() {
        db.writableDatabase.delete("call_history", null, null)
        db.notifyChanged("calls")
    }

    fun upsertLiveLocationSession(row: LiveLocationSessionRow) {
        val cv = ContentValues().apply {
            put("conversation_id", row.conversationId.trim().lowercase())
            put("conversation_type", row.conversationType.code)
            put("started_at_ms", row.startedAtMs)
            if (row.expiresAtMs == null) putNull("expires_at_ms") else put("expires_at_ms", row.expiresAtMs)
            put("last_sent_ms", row.lastSentMs)
            put("active", if (row.active) 1 else 0)
        }
        db.writableDatabase.insertWithOnConflict("live_location_sessions", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("location_sessions")
    }

    fun listActiveLiveLocationSessions(): List<LiveLocationSessionRow> {
        val out = ArrayList<LiveLocationSessionRow>()
        db.readableDatabase.rawQuery(
            "SELECT conversation_id, conversation_type, started_at_ms, expires_at_ms, last_sent_ms, active FROM live_location_sessions WHERE active = 1",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    LiveLocationSessionRow(
                        conversationId = c.getString(0),
                        conversationType = ConversationType.fromCode(c.getString(1)),
                        startedAtMs = c.getLong(2),
                        expiresAtMs = if (c.isNull(3)) null else c.getLong(3),
                        lastSentMs = c.getLong(4),
                        active = c.getInt(5) == 1,
                    ),
                )
            }
        }
        return out
    }

    fun deactivateLiveLocationSession(conversationId: String) {
        val cv = ContentValues().apply { put("active", 0) }
        db.writableDatabase.update("live_location_sessions", cv, "conversation_id = ?", arrayOf(conversationId.trim().lowercase()))
        db.notifyChanged("location_sessions")
    }

    fun addNomadBookmark(nodeHash: String, path: String, title: String) {
        val cv = ContentValues().apply {
            put("node_hash", nodeHash.trim().lowercase())
            put("path", path)
            put("title", title.ifBlank { path })
            put("added_at_ms", System.currentTimeMillis())
        }
        db.writableDatabase.insertWithOnConflict("nomad_bookmarks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("nomad")
    }

    fun listNomadBookmarks(): List<NomadBookmarkRow> {
        val out = ArrayList<NomadBookmarkRow>()
        db.readableDatabase.rawQuery("SELECT node_hash, path, title, added_at_ms FROM nomad_bookmarks ORDER BY added_at_ms DESC", null).use { c ->
            while (c.moveToNext()) out.add(NomadBookmarkRow(c.getString(0), c.getString(1), c.getString(2), c.getLong(3)))
        }
        return out
    }

    fun deleteNomadBookmark(nodeHash: String, path: String) {
        db.writableDatabase.delete("nomad_bookmarks", "node_hash = ? AND path = ?", arrayOf(nodeHash.trim().lowercase(), path))
        db.notifyChanged("nomad")
    }

    fun cacheNomadPage(nodeHash: String, path: String, markup: String) {
        val cv = ContentValues().apply {
            put("node_hash", nodeHash.trim().lowercase())
            put("path", path)
            put("enc_markup", db.vault.encryptText(markup) ?: markup)
            put("fetched_at_ms", System.currentTimeMillis())
        }
        db.writableDatabase.insertWithOnConflict("nomad_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getCachedNomadPage(nodeHash: String, path: String): String? {
        db.readableDatabase.rawQuery(
            "SELECT enc_markup FROM nomad_cache WHERE node_hash = ? AND path = ?",
            arrayOf(nodeHash.trim().lowercase(), path),
        ).use { c ->
            return if (c.moveToFirst()) db.vault.decryptText(c.getString(0)) else null
        }
    }

    private fun readAnnounce(c: android.database.Cursor): AnnounceRow = AnnounceRow(
        destHash = c.getString(0),
        identityHash = c.getString(1),
        publicKeyHex = c.getString(2),
        displayName = c.getString(3),
        aspect = c.getString(4),
        hops = c.getInt(5),
        viaInterface = c.getString(6),
        lastSeenMs = c.getLong(7),
    )
}
