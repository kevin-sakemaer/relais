package fr.sakemaer.relais.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

class ConversationPrefsAndMediaDao(private val db: RelaisDatabase) {

    fun getAllPrefs(): Map<String, ConversationPrefsRow> {
        val out = LinkedHashMap<String, ConversationPrefsRow>()
        db.readableDatabase.rawQuery(
            "SELECT conversation_id, archived, pinned, muted, updated_at_ms FROM conversation_prefs",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val row = ConversationPrefsRow(
                    conversationId = c.getString(0),
                    archived = c.getInt(1) == 1,
                    pinned = c.getInt(2) == 1,
                    muted = c.getInt(3) == 1,
                    updatedAtMs = c.getLong(4),
                )
                out[row.conversationId.lowercase()] = row
            }
        }
        return out
    }

    fun getPrefs(conversationId: String): ConversationPrefsRow {
        val clean = conversationId.trim().lowercase()
        db.readableDatabase.rawQuery(
            "SELECT conversation_id, archived, pinned, muted, updated_at_ms FROM conversation_prefs WHERE conversation_id = ?",
            arrayOf(clean),
        ).use { c ->
            if (!c.moveToFirst()) return ConversationPrefsRow(clean)
            return ConversationPrefsRow(
                conversationId = c.getString(0),
                archived = c.getInt(1) == 1,
                pinned = c.getInt(2) == 1,
                muted = c.getInt(3) == 1,
                updatedAtMs = c.getLong(4),
            )
        }
    }

    fun isMuted(conversationId: String): Boolean {
        val clean = conversationId.trim().lowercase()
        if (clean.isBlank()) return false
        db.readableDatabase.rawQuery(
            "SELECT muted FROM conversation_prefs WHERE conversation_id = ?",
            arrayOf(clean),
        ).use { c ->
            return c.moveToFirst() && c.getInt(0) == 1
        }
    }

    fun setArchived(conversationId: String, archived: Boolean) {
        val existing = getPrefs(conversationId)
        upsert(
            existing.copy(
                archived = archived,
                pinned = if (archived) false else existing.pinned,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    fun setPinned(conversationId: String, pinned: Boolean) {
        val existing = getPrefs(conversationId)
        upsert(
            existing.copy(
                pinned = pinned,
                archived = if (pinned) false else existing.archived,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    fun setMuted(conversationId: String, muted: Boolean) {
        val existing = getPrefs(conversationId)
        upsert(
            existing.copy(
                muted = muted,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    fun deletePrefs(conversationId: String) {
        val clean = conversationId.trim().lowercase()
        db.writableDatabase.delete("conversation_prefs", "conversation_id = ?", arrayOf(clean))
        db.notifyChanged("conversation_prefs")
    }

    fun countSharedMediaForConversation(conversationId: String): Int {
        val clean = conversationId.trim().lowercase()
        db.readableDatabase.rawQuery(
            """
            SELECT COUNT(*) FROM messages
            WHERE conversation_id = ?
              AND message_kind IN ('IMAGE', 'VIDEO', 'AUDIO', 'FILE', 'LOCATION')
            """.trimIndent(),
            arrayOf(clean),
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun listSharedMediaForConversation(conversationId: String, limit: Int = 500): List<MessageRow> {
        val clean = conversationId.trim().lowercase()
        val out = ArrayList<MessageRow>()
        db.readableDatabase.rawQuery(
            """
            SELECT message_hash, conversation_id, conversation_type, sender_dest_hash, outgoing,
                   enc_body, message_kind, delivery_state, attachment_path, attachment_mime,
                   attachment_name, attachment_size_bytes, media_duration_ms, enc_metadata_json,
                   reply_to_hash, enc_reply_quote, timestamp_ms, read_at_ms, delivered_at_ms, peer_read_at_ms
            FROM messages
            WHERE conversation_id = ?
              AND message_kind IN ('IMAGE', 'VIDEO', 'AUDIO', 'FILE', 'LOCATION')
            ORDER BY timestamp_ms DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(clean, limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    MessageRow(
                        messageHash = c.getString(0),
                        conversationId = c.getString(1),
                        conversationType = ConversationType.fromCode(c.getString(2)),
                        senderDestHash = c.getString(3),
                        outgoing = c.getInt(4) == 1,
                        body = db.vault.decryptText(c.getString(5)) ?: "",
                        messageKind = MessageKind.fromCode(c.getString(6)),
                        deliveryState = DeliveryState.fromCode(c.getString(7)),
                        attachmentPath = c.getString(8),
                        attachmentMime = c.getString(9),
                        attachmentName = c.getString(10),
                        attachmentSizeBytes = c.getLong(11),
                        mediaDurationMs = c.getLong(12),
                        metadataJson = db.vault.decryptText(c.getString(13)) ?: "",
                        replyToHash = c.getString(14),
                        replyQuote = db.vault.decryptText(c.getString(15)) ?: "",
                        timestampMs = c.getLong(16),
                        readAtMs = c.getLong(17),
                        deliveredAtMs = c.getLong(18),
                        peerReadAtMs = c.getLong(19),
                    ),
                )
            }
        }
        return out
    }

    private fun upsert(row: ConversationPrefsRow) {
        val clean = row.conversationId.trim().lowercase()
        val cv = ContentValues().apply {
            put("conversation_id", clean)
            put("archived", if (row.archived) 1 else 0)
            put("pinned", if (row.pinned) 1 else 0)
            put("muted", if (row.muted) 1 else 0)
            put("updated_at_ms", row.updatedAtMs)
        }
        db.writableDatabase.insertWithOnConflict("conversation_prefs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("conversation_prefs")
    }
}
