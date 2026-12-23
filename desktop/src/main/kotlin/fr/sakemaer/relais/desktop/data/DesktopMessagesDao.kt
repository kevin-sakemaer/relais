package fr.sakemaer.relais.desktop.data

import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedConversationItem
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.SharedMessageRequest
import fr.sakemaer.relais.shared.core.SharedReaction
import fr.sakemaer.relais.shared.i18n.SharedStringsCatalog

data class PendingOutboundEntry(
    val queueId: String,
    val messageHash: String,
    val targetDestHash: String,
    val groupId: String,
    val reason: String,
    val attempts: Int,
    val createdAtMs: Long,
)

class DesktopMessagesDao(
    private val db: DesktopDatabase,
    private val vault: DesktopVault,
    private val contactsDao: DesktopContactsGroupsDao,
) {
    fun upsertMessage(msg: SharedMessage, readAtMs: Long = if (msg.outgoing) msg.timestampMs else 0L) = db.withDb { conn ->
        val peerRead = if (msg.conversationId == SharedConstants.SELF_NOTE_ID && msg.outgoing && msg.peerReadAtMs <= 0L) msg.timestampMs else msg.peerReadAtMs
        val state = if (msg.conversationId == SharedConstants.SELF_NOTE_ID && msg.outgoing) SharedDeliveryState.DELIVERED else msg.deliveryState
        val existingReadAt = conn.prepareStatement("SELECT read_at_ms FROM messages WHERE message_hash = ? LIMIT 1").use { q ->
            q.setString(1, msg.messageHash)
            q.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else 0L }
        }
        val effectiveReadAt = maxOf(existingReadAt, readAtMs)
        conn.prepareStatement(
            """
            INSERT OR REPLACE INTO messages(
                message_hash, conversation_id, conversation_type, sender_dest_hash, outgoing, enc_body,
                message_kind, delivery_state, attachment_path, attachment_mime, attachment_name, attachment_size_bytes,
                media_duration_ms, enc_metadata_json, reply_to_hash, enc_reply_quote, timestamp_ms, read_at_ms, delivered_at_ms, peer_read_at_ms
            ) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """.trimIndent(),
        ).use { ps ->
            ps.setString(1, msg.messageHash)
            ps.setString(2, msg.conversationId.lowercase())
            ps.setString(3, if (msg.isGroup) "GROUP" else "DIRECT")
            ps.setString(4, msg.senderDestHash.lowercase())
            ps.setInt(5, if (msg.outgoing) 1 else 0)
            ps.setString(6, vault.encryptString(msg.body))
            ps.setString(7, msg.kind.name)
            ps.setString(8, state.name)
            ps.setString(9, msg.attachmentPath)
            ps.setString(10, msg.attachmentMime)
            ps.setString(11, msg.attachmentName)
            ps.setLong(12, msg.attachmentSizeBytes)
            ps.setLong(13, msg.mediaDurationMs)
            ps.setString(14, vault.encryptString(msg.metadataJson))
            ps.setString(15, msg.replyToHash)
            ps.setString(16, vault.encryptString(msg.replyQuote))
            ps.setLong(17, msg.timestampMs)
            ps.setLong(18, effectiveReadAt)
            ps.setLong(19, msg.deliveredAtMs)
            ps.setLong(20, peerRead)
            ps.executeUpdate()
        }
    }

    fun hasMessage(messageHash: String): Boolean = db.withDb { conn ->
        val clean = messageHash.trim()
        if (clean.isEmpty()) return@withDb false
        conn.prepareStatement("SELECT 1 FROM messages WHERE message_hash = ? LIMIT 1").use { ps ->
            ps.setString(1, clean)
            ps.executeQuery().use { rs -> rs.next() }
        }
    }

    fun isMuted(convId: String): Boolean = db.withDb { conn ->
        val clean = convId.trim().lowercase()
        if (clean.isEmpty()) return@withDb false
        conn.prepareStatement("SELECT muted FROM conversation_prefs WHERE conversation_id = ? LIMIT 1").use { ps ->
            ps.setString(1, clean)
            ps.executeQuery().use { rs -> rs.next() && rs.getInt(1) != 0 }
        }
    }

    fun hasKnownTransientId(tidHex: String): Boolean = db.withDb { conn ->
        val clean = tidHex.trim().lowercase()
        if (clean.isEmpty()) return@withDb false
        conn.prepareStatement("SELECT 1 FROM known_transient_ids WHERE transient_id = ? LIMIT 1").use { ps ->
            ps.setString(1, clean)
            ps.executeQuery().use { rs -> rs.next() }
        }
    }

    fun recordKnownTransientId(tidHex: String, seenAtMs: Long = System.currentTimeMillis()) = db.withDb { conn ->
        val clean = tidHex.trim().lowercase()
        if (clean.isEmpty()) return@withDb
        conn.prepareStatement("INSERT OR REPLACE INTO known_transient_ids(transient_id, seen_at_ms) VALUES(?,?)").use { ps ->
            ps.setString(1, clean); ps.setLong(2, seenAtMs); ps.executeUpdate()
        }
    }

    fun pruneKnownTransientIds(cutoffMs: Long): Int = db.withDb { conn ->
        conn.prepareStatement("DELETE FROM known_transient_ids WHERE seen_at_ms < ?").use { ps ->
            ps.setLong(1, cutoffMs); ps.executeUpdate()
        }
    }

    fun updateDeliveryState(messageHash: String, state: SharedDeliveryState, deliveredAtMs: Long = 0L) = db.withDb { conn ->
        conn.prepareStatement(
            "UPDATE messages SET delivery_state = ?, delivered_at_ms = CASE WHEN ? > 0 THEN ? ELSE delivered_at_ms END WHERE message_hash = ? AND (peer_read_at_ms = 0 OR ? = 'DELIVERED')",
        ).use { ps ->
            ps.setString(1, state.name); ps.setLong(2, deliveredAtMs); ps.setLong(3, deliveredAtMs); ps.setString(4, messageHash); ps.setString(5, state.name)
            ps.executeUpdate()
        }
    }

    fun resolveLocalMessageHash(hashOrWire: String): String = db.withDb { conn ->
        val clean = hashOrWire.trim()
        if (clean.isEmpty()) return@withDb ""
        conn.prepareStatement("SELECT message_hash FROM message_wire_hashes WHERE wire_hash = ? LIMIT 1").use { ps ->
            ps.setString(1, clean)
            ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else clean }
        }
    }

    fun markPeerReadByHashOrWire(hashOrWire: String, readAtMs: Long) {
        DesktopReadReceiptQueries.markOutgoingMessagesReadByPeer(db, null, listOf(hashOrWire), readAtMs)
    }

    fun markOutgoingMessagesReadByPeer(peerDestHash: String, wireOrLocalHashes: List<String>, readAtMs: Long): Int =
        DesktopReadReceiptQueries.markOutgoingMessagesReadByPeer(db, peerDestHash, wireOrLocalHashes, readAtMs)

    internal fun listRecentReadReceiptCandidates(peerDestHash: String, nowMs: Long = System.currentTimeMillis(), limit: Int = 5) =
        DesktopReadReceiptQueries.listRecentReadReceiptCandidates(db, peerDestHash, nowMs, limit)
    fun hasPendingReadReceiptsForPeer(peerDestHash: String) = DesktopReadReceiptQueries.hasPendingReadReceiptsForPeer(db, peerDestHash)
    fun clearPendingReadReceipts(peerDestHash: String, hashes: List<String>) = DesktopReadReceiptQueries.clearPendingReadReceipts(db, peerDestHash, hashes)
    fun transitionPendingReadReceiptsToDirectConfirm(peerDestHash: String, hashes: List<String>, nextRetryMs: Long) =
        DesktopReadReceiptQueries.transitionPendingReadReceiptsToDirectConfirm(db, peerDestHash, hashes, nextRetryMs)

    fun linkWireHash(wireHash: String, messageHash: String, recipientDest: String) = db.withDb { conn ->
        conn.prepareStatement("INSERT OR REPLACE INTO message_wire_hashes(wire_hash, message_hash, recipient_dest_hash) VALUES(?,?,?)").use { ps ->
            ps.setString(1, wireHash); ps.setString(2, messageHash); ps.setString(3, recipientDest.lowercase()); ps.executeUpdate()
        }
    }

    fun markConversationRead(convId: String): List<String> = db.withDb { conn ->
        val newlyRead = ArrayList<String>()
        val clean = convId.trim().lowercase()
        val now = System.currentTimeMillis()
        conn.prepareStatement("SELECT message_hash FROM messages WHERE conversation_id = ? AND outgoing = 0 AND read_at_ms = 0").use { ps ->
            ps.setString(1, clean)
            ps.executeQuery().use { rs -> while (rs.next()) newlyRead += rs.getString(1) }
        }
        if (newlyRead.isNotEmpty()) {
            conn.prepareStatement("UPDATE messages SET read_at_ms = ? WHERE conversation_id = ? AND outgoing = 0 AND read_at_ms = 0").use { ps ->
                ps.setLong(1, now); ps.setString(2, clean); ps.executeUpdate()
            }
        }
        newlyRead
    }

    fun listMessages(convId: String, limit: Int = 250): List<SharedMessage> = db.withDb { conn ->
        val clean = convId.trim().lowercase()
        val reactionsByMsg = loadReactionsMap(conn, clean)
        val out = ArrayList<SharedMessage>()
        conn.prepareStatement(
            "$SELECT_MSG_COLS FROM messages WHERE conversation_id = ? ORDER BY timestamp_ms DESC LIMIT ?",
        ).use { ps ->
            ps.setString(1, clean)
            ps.setInt(2, limit.coerceAtLeast(1))
            ps.executeQuery().use { rs -> while (rs.next()) out += rowToMessage(rs, reactionsByMsg[rs.getString(1)].orEmpty()) }
        }
        out.reverse()
        out
    }

    fun countSharedMedia(convId: String): Int = db.withDb { conn ->
        conn.prepareStatement("SELECT COUNT(*) FROM messages WHERE conversation_id = ? AND message_kind IN ('IMAGE', 'VIDEO', 'AUDIO', 'FILE', 'LOCATION')").use { ps ->
            ps.setString(1, convId.trim().lowercase()); ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 0 }
        }
    }

    fun listVideosMissingPreview(limit: Int = 64): List<Triple<String, String, Long>> = db.withDb { conn ->
        val out = ArrayList<Triple<String, String, Long>>()
        conn.prepareStatement("SELECT message_hash, attachment_path, media_duration_ms FROM messages WHERE message_kind = 'VIDEO' AND attachment_path != '' AND (enc_metadata_json IS NULL OR enc_metadata_json = '') LIMIT ?").use { ps ->
            ps.setInt(1, limit)
            ps.executeQuery().use { rs -> while (rs.next()) out += Triple(rs.getString(1), rs.getString(2), rs.getLong(3)) }
        }
        out
    }

    fun updateMediaPreviewMetadata(messageHash: String, metadataJson: String, durationMs: Long) = db.withDb { conn ->
        conn.prepareStatement("UPDATE messages SET enc_metadata_json = CASE WHEN ? <> '' THEN ? ELSE enc_metadata_json END, media_duration_ms = CASE WHEN media_duration_ms <= 0 AND ? > 0 THEN ? ELSE media_duration_ms END WHERE message_hash = ?").use { ps ->
            val enc = vault.encryptString(metadataJson)
            ps.setString(1, enc); ps.setString(2, enc); ps.setLong(3, durationMs); ps.setLong(4, durationMs); ps.setString(5, messageHash); ps.executeUpdate()
        }
    }

    fun getMessage(hash: String): SharedMessage? = db.withDb { conn ->
        conn.prepareStatement(
            "SELECT message_hash, conversation_id, conversation_type, sender_dest_hash, outgoing, enc_body, message_kind, delivery_state, attachment_path, attachment_mime, attachment_name, attachment_size_bytes, media_duration_ms, enc_metadata_json, COALESCE((SELECT w.message_hash FROM message_wire_hashes w WHERE w.wire_hash = messages.reply_to_hash LIMIT 1), messages.reply_to_hash), enc_reply_quote, timestamp_ms, delivered_at_ms, peer_read_at_ms, read_at_ms FROM messages WHERE message_hash = ?",
        ).use { ps ->
            ps.setString(1, hash)
            ps.executeQuery().use { rs -> if (rs.next()) rowToMessage(rs, emptyList()) else null }
        }
    }

    fun deleteMessage(messageHash: String) = db.withDb { conn ->
        val path = conn.prepareStatement("SELECT attachment_path FROM messages WHERE message_hash = ?").use { ps ->
            ps.setString(1, messageHash); ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else "" }
        }
        if (path.isNotBlank()) vault.deleteAttachment(path)
        conn.prepareStatement("DELETE FROM messages WHERE message_hash = ?").use { it.setString(1, messageHash); it.executeUpdate() }
    }

    fun deleteConversation(convId: String) = db.withDb { conn ->
        val clean = convId.trim().lowercase()
        conn.prepareStatement("SELECT attachment_path FROM messages WHERE conversation_id = ?").use { ps ->
            ps.setString(1, clean)
            ps.executeQuery().use { rs -> while (rs.next()) vault.deleteAttachment(rs.getString(1)) }
        }
        conn.prepareStatement("DELETE FROM messages WHERE conversation_id = ?").use { it.setString(1, clean); it.executeUpdate() }
        conn.prepareStatement("DELETE FROM conversation_prefs WHERE conversation_id = ?").use { it.setString(1, clean); it.executeUpdate() }
    }

    fun toggleReaction(targetHash: String, convId: String, senderHash: String, emoji: String, remove: Boolean): Boolean = db.withDb { conn ->
        val resolved = resolveLocalMessageHash(targetHash)
        if (resolved.isEmpty()) return@withDb false
        val cleanSender = senderHash.lowercase()
        if (remove) {
            conn.prepareStatement("DELETE FROM message_reactions WHERE target_hash = ? AND sender_hash = ? AND emoji = ?").use { ps ->
                ps.setString(1, resolved); ps.setString(2, cleanSender); ps.setString(3, emoji); ps.executeUpdate() > 0
            }
        } else {
            val targetExists = conn.prepareStatement("SELECT 1 FROM messages WHERE message_hash = ? LIMIT 1").use { ps ->
                ps.setString(1, resolved); ps.executeQuery().use { rs -> rs.next() }
            }
            if (!targetExists) return@withDb false
            val alreadyExists = conn.prepareStatement("SELECT 1 FROM message_reactions WHERE target_hash = ? AND sender_hash = ? AND emoji = ? LIMIT 1").use { ps ->
                ps.setString(1, resolved); ps.setString(2, cleanSender); ps.setString(3, emoji); ps.executeQuery().use { rs -> rs.next() }
            }
            if (alreadyExists) return@withDb false
            conn.prepareStatement("INSERT OR REPLACE INTO message_reactions(target_hash, conversation_id, sender_hash, emoji, timestamp_ms) VALUES(?,?,?,?,?)").use { ps ->
                ps.setString(1, resolved); ps.setString(2, convId.lowercase()); ps.setString(3, cleanSender); ps.setString(4, emoji); ps.setLong(5, System.currentTimeMillis())
                ps.executeUpdate() > 0
            }
        }
    }

    fun enqueueOutbound(
        queueId: String, messageHash: String, targetDest: String, groupId: String = "",
        reason: String = "RETRY", attempts: Int = 0,
        nextRetryMs: Long = System.currentTimeMillis() + 5_000L, createdAtMs: Long = System.currentTimeMillis(),
    ) = db.withDb { conn ->
        conn.prepareStatement("INSERT OR REPLACE INTO pending_outbound_queue(queue_id, message_hash, target_dest_hash, group_id, reason, attempts, next_retry_ms, created_at_ms) VALUES(?,?,?,?,?,?,?,?)").use { ps ->
            ps.setString(1, queueId); ps.setString(2, messageHash); ps.setString(3, targetDest.lowercase())
            ps.setString(4, groupId.lowercase()); ps.setString(5, reason); ps.setInt(6, attempts); ps.setLong(7, nextRetryMs); ps.setLong(8, createdAtMs)
            ps.executeUpdate()
        }
    }

    fun listDueQueueEntries(nowMs: Long = System.currentTimeMillis(), targetDestHash: String? = null): List<PendingOutboundEntry> = db.withDb { conn ->
        val out = ArrayList<PendingOutboundEntry>()
        val sql = if (targetDestHash != null) {
            "SELECT queue_id, message_hash, target_dest_hash, group_id, reason, attempts, created_at_ms FROM pending_outbound_queue WHERE target_dest_hash = ? ORDER BY created_at_ms ASC"
        } else {
            "SELECT queue_id, message_hash, target_dest_hash, group_id, reason, attempts, created_at_ms FROM pending_outbound_queue WHERE next_retry_ms <= ? ORDER BY created_at_ms ASC LIMIT 40"
        }
        conn.prepareStatement(sql).use { ps ->
            if (targetDestHash != null) ps.setString(1, targetDestHash.trim().lowercase()) else ps.setLong(1, nowMs)
            ps.executeQuery().use { rs ->
                while (rs.next()) out += PendingOutboundEntry(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6), rs.getLong(7))
            }
        }
        out
    }

    fun removeQueueEntry(queueId: String) = db.withDb { conn ->
        conn.prepareStatement("DELETE FROM pending_outbound_queue WHERE queue_id = ?").use { it.setString(1, queueId); it.executeUpdate() }
    }

    fun removeQueueEntriesForMessage(messageHash: String) = db.withDb { conn ->
        conn.prepareStatement("DELETE FROM pending_outbound_queue WHERE message_hash = ?").use { it.setString(1, messageHash); it.executeUpdate() }
    }

    fun bumpQueueRetry(queueId: String, attempts: Int) = db.withDb { conn ->
        val backoff = (10_000L shl attempts.coerceAtMost(5)).coerceAtMost(300_000L)
        conn.prepareStatement("UPDATE pending_outbound_queue SET attempts = ?, next_retry_ms = ? WHERE queue_id = ?").use { ps ->
            ps.setInt(1, attempts + 1); ps.setLong(2, System.currentTimeMillis() + backoff); ps.setString(3, queueId); ps.executeUpdate()
        }
    }

    fun countPendingQueue(): Int = db.withDb { conn ->
        conn.createStatement().use { it.executeQuery("SELECT COUNT(*) FROM pending_outbound_queue").use { rs -> if (rs.next()) rs.getInt(1) else 0 } }
    }

    fun setPref(convId: String, column: String, value: Boolean) = db.withDb { conn ->
        val clean = convId.trim().lowercase()
        conn.prepareStatement("INSERT OR IGNORE INTO conversation_prefs(conversation_id) VALUES(?)").use { it.setString(1, clean); it.executeUpdate() }
        conn.prepareStatement("UPDATE conversation_prefs SET $column = ?, updated_at_ms = ? WHERE conversation_id = ?").use { ps ->
            ps.setInt(1, if (value) 1 else 0); ps.setLong(2, System.currentTimeMillis()); ps.setString(3, clean); ps.executeUpdate()
        }
    }

    fun listConversations(includePendingRequests: Boolean = false): List<SharedConversationItem> {
        val trusted = contactsDao.listContactsByTrust("TRUSTED")
        val peers = if (includePendingRequests) trusted + contactsDao.listContactsByTrust("REQUEST_PENDING") else trusted
        val groups = contactsDao.listGroups("ACTIVE")
        val prefs = HashMap<String, Triple<Boolean, Boolean, Boolean>>()
        val unreadCounts = HashMap<String, Int>()
        val latestByConv = HashMap<String, SharedMessage>()
        db.withDb { conn ->
            conn.createStatement().use { st ->
                st.executeQuery("SELECT conversation_id, archived, pinned, muted FROM conversation_prefs").use { rs ->
                    while (rs.next()) prefs[rs.getString(1)] = Triple(rs.getInt(2) != 0, rs.getInt(3) != 0, rs.getInt(4) != 0)
                }
                st.executeQuery("SELECT conversation_id, COUNT(*) FROM messages WHERE outgoing = 0 AND read_at_ms = 0 GROUP BY conversation_id").use { rs ->
                    while (rs.next()) unreadCounts[rs.getString(1)] = rs.getInt(2)
                }
                st.executeQuery(
                    "SELECT m.message_hash, m.conversation_id, m.conversation_type, m.sender_dest_hash, m.outgoing, m.enc_body, m.message_kind, m.delivery_state, m.attachment_path, m.attachment_mime, m.attachment_name, m.attachment_size_bytes, m.media_duration_ms, m.enc_metadata_json, m.reply_to_hash, m.enc_reply_quote, m.timestamp_ms, m.delivered_at_ms, m.peer_read_at_ms, m.read_at_ms FROM messages m INNER JOIN (SELECT conversation_id AS cid, MAX(timestamp_ms) AS max_ts FROM messages GROUP BY conversation_id) latest ON m.conversation_id = latest.cid AND m.timestamp_ms = latest.max_ts ORDER BY m.timestamp_ms DESC, m.rowid DESC",
                ).use { rs ->
                    while (rs.next()) { val msg = rowToMessage(rs, emptyList()); latestByConv.putIfAbsent(msg.conversationId, msg) }
                }
            }
        }
        val items = ArrayList<SharedConversationItem>()
        val selfLast = latestByConv[SharedConstants.SELF_NOTE_ID]
        val selfPref = prefs[SharedConstants.SELF_NOTE_ID] ?: Triple(false, false, false)
        items += SharedConversationItem(
            id = SharedConstants.SELF_NOTE_ID, title = SharedStringsCatalog.resolve("self_note_title"),
            isGroup = false, lastMessage = selfLast, unreadCount = 0,
            sortTimestampMs = selfLast?.timestampMs ?: 0L, isPinned = selfPref.second,
            isArchived = false, isMuted = selfPref.third, isSelfNote = true,
        )
        for (c in peers) {
            val last = latestByConv[c.destHash]
            if (!c.isTrusted && last == null) continue
            val pref = prefs[c.destHash] ?: Triple(false, false, false)
            val unread = unreadCounts[c.destHash] ?: 0
            items += SharedConversationItem(c.destHash, c.displayName, false, last, unread, last?.timestampMs ?: 0L, pref.second, pref.first, pref.third)
        }
        for (g in groups) {
            val last = latestByConv[g.groupId]
            val pref = prefs[g.groupId] ?: Triple(false, false, false)
            val unread = unreadCounts[g.groupId] ?: 0
            items += SharedConversationItem(g.groupId, g.name, true, last, unread, last?.timestampMs ?: 0L, pref.second, pref.first, pref.third)
        }
        return items.sortedWith(compareByDescending<SharedConversationItem> { it.isPinned }.thenByDescending { it.sortTimestampMs })
    }

    fun listPendingRequests(): List<SharedMessageRequest> = contactsDao.listContactsByTrust("REQUEST_PENDING").mapNotNull { c ->
        val msgs = listMessages(c.destHash, limit = 5)
        val last = msgs.lastOrNull() ?: return@mapNotNull null
        SharedMessageRequest(c, last.body, msgs.any { it.kind != SharedMessageKind.TEXT && it.attachmentPath.isBlank() })
    }

    private fun loadReactionsMap(conn: java.sql.Connection, convId: String): Map<String, List<SharedReaction>> {
        val m = HashMap<String, MutableList<SharedReaction>>()
        conn.prepareStatement("SELECT target_hash, sender_hash, emoji, timestamp_ms FROM message_reactions WHERE conversation_id = ?").use { ps ->
            ps.setString(1, convId)
            ps.executeQuery().use { rs ->
                while (rs.next()) m.getOrPut(rs.getString(1)) { ArrayList() }.add(SharedReaction(rs.getString(2), rs.getString(3), rs.getLong(4)))
            }
        }
        return m
    }

    private fun rowToMessage(rs: java.sql.ResultSet, reactions: List<SharedReaction>) = SharedMessage(
        messageHash = rs.getString(1),
        conversationId = rs.getString(2),
        isGroup = rs.getString(3) == "GROUP",
        senderDestHash = rs.getString(4),
        outgoing = rs.getInt(5) != 0,
        body = vault.decryptString(rs.getString(6)),
        kind = runCatching { SharedMessageKind.valueOf(rs.getString(7)) }.getOrDefault(SharedMessageKind.TEXT),
        deliveryState = runCatching { SharedDeliveryState.valueOf(rs.getString(8)) }.getOrDefault(SharedDeliveryState.SENT),
        attachmentPath = rs.getString(9),
        attachmentMime = rs.getString(10),
        attachmentName = rs.getString(11),
        attachmentSizeBytes = rs.getLong(12),
        mediaDurationMs = rs.getLong(13),
        metadataJson = vault.decryptString(rs.getString(14)),
        replyToHash = rs.getString(15),
        replyQuote = vault.decryptString(rs.getString(16)),
        timestampMs = rs.getLong(17),
        deliveredAtMs = rs.getLong(18),
        peerReadAtMs = rs.getLong(19),
        readAtMs = rs.getLong(20),
        reactions = reactions,
    )

    private companion object {
        const val SELECT_MSG_COLS =
            "SELECT message_hash, conversation_id, conversation_type, sender_dest_hash, outgoing, enc_body, message_kind, delivery_state, attachment_path, attachment_mime, attachment_name, attachment_size_bytes, media_duration_ms, enc_metadata_json, COALESCE((SELECT w.message_hash FROM message_wire_hashes w WHERE w.wire_hash = messages.reply_to_hash LIMIT 1), messages.reply_to_hash), enc_reply_quote, timestamp_ms, delivered_at_ms, peer_read_at_ms, read_at_ms"
    }
}
