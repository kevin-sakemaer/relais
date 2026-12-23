package fr.sakemaer.relais.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import fr.sakemaer.relais.data.mapper.toDomain
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy

class MessagesAndQueueDao(private val db: RelaisDatabase) {

    data class ConversationSummary(
        val conversationId: String,
        val conversationType: ConversationType,
        val lastMessage: MessageRow?,
        val unreadCount: Int,
    )

    fun upsertMessage(row: MessageRow) {
        val encBody = if (row.body.isNotEmpty()) db.vault.encryptText(row.body) ?: row.body else ""
        val encMeta = if (row.metadataJson.isNotEmpty()) db.vault.encryptText(row.metadataJson) ?: row.metadataJson else ""
        val encQuote = if (row.replyQuote.isNotEmpty()) db.vault.encryptText(row.replyQuote) ?: row.replyQuote else ""
        val effectiveReadAt = if (!row.outgoing && row.readAtMs == 0L) getMessage(row.messageHash)?.readAtMs ?: 0L else row.readAtMs

        val cv = ContentValues().apply {
            put("message_hash", row.messageHash)
            put("conversation_id", row.conversationId.trim().lowercase())
            put("conversation_type", row.conversationType.code)
            put("sender_dest_hash", row.senderDestHash.trim().lowercase())
            put("outgoing", if (row.outgoing) 1 else 0)
            put("enc_body", encBody)
            put("message_kind", row.messageKind.code)
            put("delivery_state", row.deliveryState.code)
            put("attachment_path", row.attachmentPath)
            put("attachment_mime", row.attachmentMime)
            put("attachment_name", row.attachmentName)
            put("attachment_size_bytes", row.attachmentSizeBytes)
            put("media_duration_ms", row.mediaDurationMs)
            put("enc_metadata_json", encMeta)
            put("reply_to_hash", row.replyToHash.trim().lowercase())
            put("enc_reply_quote", encQuote)
            put("timestamp_ms", row.timestampMs)
            put("read_at_ms", effectiveReadAt)
            put("delivered_at_ms", row.deliveredAtMs)
            put("peer_read_at_ms", row.peerReadAtMs)
        }
        db.writableDatabase.insertWithOnConflict("messages", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("messages")
    }

    fun updateDeliveryState(
        messageHash: String,
        state: DeliveryState,
        updatedAtMs: Long = System.currentTimeMillis(),
    ) {
        val existing = getMessage(messageHash) ?: return
        if (!ReadReceiptDeliveryPolicy.shouldAllowDeliveryStateTransition(existing.peerReadAtMs, state.toDomain())) return
        val cv = ContentValues().apply {
            put("delivery_state", state.code)
            if (existing.deliveredAtMs == 0L &&
                (state == DeliveryState.DELIVERED || state == DeliveryState.SENT_RELAY || state == DeliveryState.SENT_DIRECT)
            ) {
                put("delivered_at_ms", updatedAtMs)
            }
        }
        val where = if (state == DeliveryState.DELIVERED) "message_hash = ?" else "message_hash = ? AND peer_read_at_ms = 0"
        val updated = db.writableDatabase.update("messages", cv, where, arrayOf(messageHash))
        if (updated > 0) db.notifyChanged("messages")
    }

    fun getMessage(messageHash: String): MessageRow? {
        db.readableDatabase.rawQuery(
            "$SELECT_COLS FROM messages m WHERE m.message_hash = ?",
            arrayOf(messageHash),
        ).use { c -> return if (c.moveToFirst()) readRow(c) else null }
    }

    fun listMessages(conversationId: String, limit: Int = 200): List<MessageRow> {
        val out = ArrayList<MessageRow>()
        db.readableDatabase.rawQuery(
            "$SELECT_COLS FROM messages m WHERE m.conversation_id = ? ORDER BY m.timestamp_ms DESC LIMIT ?",
            arrayOf(conversationId.trim().lowercase(), limit.toString()),
        ).use { c -> while (c.moveToNext()) out.add(readRow(c)) }
        return out
    }

    fun markConversationRead(conversationId: String, readAtMs: Long = System.currentTimeMillis()) {
        markConversationReadReturningHashes(conversationId, readAtMs)
    }

    fun markConversationReadReturningHashes(
        conversationId: String,
        readAtMs: Long = System.currentTimeMillis(),
    ): List<String> {
        val cleanConv = conversationId.trim().lowercase()
        val newlyRead = ArrayList<String>()
        db.readableDatabase.rawQuery(
            "SELECT message_hash FROM messages WHERE conversation_id = ? AND outgoing = 0 AND read_at_ms = 0",
            arrayOf(cleanConv),
        ).use { c ->
            while (c.moveToNext()) newlyRead.add(c.getString(0))
        }
        if (newlyRead.isEmpty()) return emptyList()
        val cv = ContentValues().apply { put("read_at_ms", readAtMs) }
        db.writableDatabase.update(
            "messages",
            cv,
            "conversation_id = ? AND outgoing = 0 AND read_at_ms = 0",
            arrayOf(cleanConv),
        )
        db.notifyChanged("messages")
        return newlyRead
    }

    fun recordWireMessageHash(wireHashHex: String, localMessageHash: String, recipientDestHash: String) {
        val cleanWire = wireHashHex.trim().lowercase()
        if (cleanWire.isBlank() || localMessageHash.isBlank()) return
        val cv = ContentValues().apply {
            put("wire_hash", cleanWire)
            put("message_hash", localMessageHash)
            put("recipient_dest_hash", recipientDestHash.trim().lowercase())
        }
        db.writableDatabase.insertWithOnConflict("message_wire_hashes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun resolveLocalMessageHash(wireOrLocalHash: String): String {
        val clean = wireOrLocalHash.trim().lowercase()
        if (clean.isBlank()) return ""
        db.readableDatabase.rawQuery(
            "SELECT message_hash FROM message_wire_hashes WHERE wire_hash = ?",
            arrayOf(clean),
        ).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return clean
    }

    fun markOutgoingMessagesReadByPeer(peerDestHash: String, wireOrLocalHashes: List<String>, readAtMs: Long): Int {
        val cleanPeer = peerDestHash.trim().lowercase()
        if (cleanPeer.isBlank() || wireOrLocalHashes.isEmpty()) return 0
        var totalUpdated = 0
        var maxMatchedTimestampMs = 0L
        val effectiveReadAt = readAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        for (rawHash in wireOrLocalHashes) {
            val resolved = resolveLocalMessageHash(rawHash)
            if (resolved.isBlank()) continue
            val existing = getMessage(resolved)
                ?.takeIf { it.outgoing && it.conversationId.equals(cleanPeer, ignoreCase = true) }
                ?: continue
            if (existing.timestampMs > maxMatchedTimestampMs) maxMatchedTimestampMs = existing.timestampMs
            if (existing.peerReadAtMs > 0L) continue
            val cv = ContentValues().apply {
                put("peer_read_at_ms", effectiveReadAt)
                put("delivery_state", DeliveryState.DELIVERED.code)
                if (existing.deliveredAtMs == 0L) put("delivered_at_ms", effectiveReadAt)
            }
            val n = db.writableDatabase.update("messages", cv, "message_hash = ? AND outgoing = 1 AND peer_read_at_ms = 0", arrayOf(existing.messageHash))
            if (n > 0) {
                db.writableDatabase.delete(
                    "pending_outbound_queue",
                    "message_hash = ? AND target_dest_hash = ? AND reason NOT IN (?, ?)",
                    arrayOf(existing.messageHash, cleanPeer, ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT, ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM),
                )
            }
            totalUpdated += n
        }
        totalUpdated += MessagesReadReceiptQueries.cascadeEarlierDeliveredRead(db, cleanPeer, maxMatchedTimestampMs, effectiveReadAt)
        if (totalUpdated > 0) db.notifyChanged("messages")
        return totalUpdated
    }

    internal fun listRecentReadReceiptCandidates(peerDestHash: String, nowMs: Long = System.currentTimeMillis(), limit: Int = 5) =
        MessagesReadReceiptQueries.listRecentReadReceiptCandidates(db, peerDestHash, nowMs, limit)
    fun hasPendingReadReceiptsForPeer(peerDestHash: String) = MessagesReadReceiptQueries.hasPendingReadReceiptsForPeer(db, peerDestHash)
    fun clearPendingReadReceipts(peerDestHash: String, hashes: List<String>) = MessagesReadReceiptQueries.clearPendingReadReceipts(db, peerDestHash, hashes)
    fun transitionPendingReadReceiptsToDirectConfirm(peerDestHash: String, hashes: List<String>, nextRetryMs: Long) =
        MessagesReadReceiptQueries.transitionPendingReadReceiptsToDirectConfirm(db, peerDestHash, hashes, nextRetryMs)

    fun deleteMessage(messageHash: String): String? {
        val existing = getMessage(messageHash)
        db.writableDatabase.delete("messages", "message_hash = ?", arrayOf(messageHash))
        db.writableDatabase.delete("pending_outbound_queue", "message_hash = ?", arrayOf(messageHash))
        db.writableDatabase.delete("message_reactions", "target_hash = ?", arrayOf(messageHash))
        db.writableDatabase.delete("message_wire_hashes", "message_hash = ?", arrayOf(messageHash))
        db.notifyChanged("messages")
        return existing?.attachmentPath?.takeIf { it.isNotBlank() }
    }

    fun clearConversation(conversationId: String): List<String> {
        val clean = conversationId.trim().lowercase()
        val paths = ArrayList<String>()
        db.readableDatabase.rawQuery(
            "SELECT attachment_path FROM messages WHERE conversation_id = ? AND attachment_path != ''",
            arrayOf(clean),
        ).use { c ->
            while (c.moveToNext()) paths.add(c.getString(0))
        }
        db.writableDatabase.delete(
            "message_wire_hashes",
            "recipient_dest_hash = ? OR message_hash IN (SELECT message_hash FROM messages WHERE conversation_id = ?)",
            arrayOf(clean, clean),
        )
        db.writableDatabase.delete("messages", "conversation_id = ?", arrayOf(clean))
        db.writableDatabase.delete("message_reactions", "conversation_id = ?", arrayOf(clean))
        db.writableDatabase.delete("pending_outbound_queue", "target_dest_hash = ? OR group_id = ?", arrayOf(clean, clean))
        db.notifyChanged("messages")
        return paths
    }

    fun getConversationSummaries(): Map<String, ConversationSummary> {
        val out = LinkedHashMap<String, ConversationSummary>()
        val unreadCounts = HashMap<String, Int>()
        db.readableDatabase.rawQuery(
            "SELECT conversation_id, COUNT(*) FROM messages WHERE outgoing = 0 AND read_at_ms = 0 GROUP BY conversation_id",
            null,
        ).use { c ->
            while (c.moveToNext()) unreadCounts[c.getString(0)] = c.getInt(1)
        }
        db.readableDatabase.rawQuery(
            """
            $SELECT_COLS FROM messages m
            INNER JOIN (
                SELECT conversation_id AS cid, MAX(timestamp_ms) AS max_ts FROM messages GROUP BY conversation_id
            ) latest ON m.conversation_id = latest.cid AND m.timestamp_ms = latest.max_ts
            ORDER BY m.timestamp_ms DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val msg = readRow(c)
                if (!out.containsKey(msg.conversationId)) {
                    out[msg.conversationId] = ConversationSummary(
                        conversationId = msg.conversationId,
                        conversationType = msg.conversationType,
                        lastMessage = msg,
                        unreadCount = unreadCounts[msg.conversationId] ?: 0,
                    )
                }
            }
        }
        return out
    }

    fun totalUnreadTrustedCount(): Int {
        db.readableDatabase.rawQuery(
            """
            SELECT COUNT(*) FROM messages m
            LEFT JOIN contacts c ON m.conversation_id = c.dest_hash AND m.conversation_type = 'DIRECT'
            WHERE m.outgoing = 0 AND m.read_at_ms = 0
              AND (m.conversation_type = 'GROUP' OR c.trust_state = 'TRUSTED')
            """.trimIndent(),
            null,
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun upsertReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {
        val resolvedTarget = resolveLocalMessageHash(targetHash)
        val cv = ContentValues().apply {
            put("target_hash", resolvedTarget)
            put("conversation_id", conversationId.trim().lowercase())
            put("sender_hash", senderHash.trim().lowercase())
            put("emoji", emoji)
            put("timestamp_ms", tsMs)
        }
        db.writableDatabase.insertWithOnConflict("message_reactions", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("reactions")
    }

    fun deleteReaction(targetHash: String, senderHash: String, emoji: String) {
        val resolvedTarget = resolveLocalMessageHash(targetHash)
        db.writableDatabase.delete(
            "message_reactions",
            "target_hash = ? AND sender_hash = ? AND emoji = ?",
            arrayOf(resolvedTarget, senderHash.trim().lowercase(), emoji),
        )
        db.notifyChanged("reactions")
    }

    fun listReactionsForConversation(conversationId: String): Map<String, List<ReactionRow>> {
        val out = LinkedHashMap<String, ArrayList<ReactionRow>>()
        db.readableDatabase.rawQuery(
            """
            SELECT target_hash, conversation_id, sender_hash, emoji, timestamp_ms
            FROM message_reactions WHERE conversation_id = ? ORDER BY timestamp_ms ASC
            """.trimIndent(),
            arrayOf(conversationId.trim().lowercase()),
        ).use { c ->
            while (c.moveToNext()) {
                val r = ReactionRow(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4))
                out.getOrPut(r.targetHash) { ArrayList() }.add(r)
            }
        }
        return out
    }

    fun enqueueOutbound(row: PendingOutboundRow) {
        val cv = ContentValues().apply {
            put("queue_id", row.queueId)
            put("message_hash", row.messageHash)
            put("target_dest_hash", row.targetDestHash.trim().lowercase())
            put("group_id", row.groupId.trim().lowercase())
            put("reason", row.reason)
            put("attempts", row.attempts)
            put("next_retry_ms", row.nextRetryMs)
            put("created_at_ms", row.createdAtMs)
        }
        db.writableDatabase.insertWithOnConflict("pending_outbound_queue", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("queue")
    }

    fun listDueQueueItems(nowMs: Long, targetDestHash: String? = null): List<PendingOutboundRow> {
        val out = ArrayList<PendingOutboundRow>()
        val sql = if (targetDestHash != null) {
            "SELECT queue_id, message_hash, target_dest_hash, group_id, reason, attempts, next_retry_ms, created_at_ms FROM pending_outbound_queue WHERE target_dest_hash = ? ORDER BY created_at_ms ASC"
        } else {
            "SELECT queue_id, message_hash, target_dest_hash, group_id, reason, attempts, next_retry_ms, created_at_ms FROM pending_outbound_queue WHERE next_retry_ms <= ? ORDER BY created_at_ms ASC LIMIT 24"
        }
        val args = if (targetDestHash != null) arrayOf(targetDestHash.trim().lowercase()) else arrayOf(nowMs.toString())
        db.readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                out.add(
                    PendingOutboundRow(
                        queueId = c.getString(0),
                        messageHash = c.getString(1),
                        targetDestHash = c.getString(2),
                        groupId = c.getString(3),
                        reason = c.getString(4),
                        attempts = c.getInt(5),
                        nextRetryMs = c.getLong(6),
                        createdAtMs = c.getLong(7),
                    ),
                )
            }
        }
        return out
    }

    fun removeQueueItem(queueId: String) {
        db.writableDatabase.delete("pending_outbound_queue", "queue_id = ?", arrayOf(queueId))
    }

    fun removeQueueItemsForMessage(messageHash: String) {
        db.writableDatabase.delete("pending_outbound_queue", "message_hash = ?", arrayOf(messageHash))
    }

    fun countPendingQueueForMessage(messageHash: String): Int {
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM pending_outbound_queue WHERE message_hash = ?",
            arrayOf(messageHash),
        ).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun listOrphanSendingMessages(): List<MessageRow> {
        val out = ArrayList<MessageRow>()
        db.readableDatabase.rawQuery(
            "$SELECT_COLS FROM messages m WHERE m.outgoing = 1 AND m.delivery_state = ? ORDER BY m.timestamp_ms ASC",
            arrayOf(DeliveryState.SENDING.code),
        ).use { c -> while (c.moveToNext()) out.add(readRow(c)) }
        return out
    }

    private fun readRow(c: android.database.Cursor): MessageRow = MessageRow(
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
    )

    companion object {
        private const val SELECT_COLS = """
            SELECT m.message_hash, m.conversation_id, m.conversation_type, m.sender_dest_hash, m.outgoing,
                   m.enc_body, m.message_kind, m.delivery_state, m.attachment_path, m.attachment_mime,
                   m.attachment_name, m.attachment_size_bytes, m.media_duration_ms, m.enc_metadata_json,
                   COALESCE((SELECT w.message_hash FROM message_wire_hashes w WHERE w.wire_hash = m.reply_to_hash LIMIT 1), m.reply_to_hash),
                   m.enc_reply_quote, m.timestamp_ms, m.read_at_ms, m.delivered_at_ms, m.peer_read_at_ms
        """
    }
}
