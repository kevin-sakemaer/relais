package fr.sakemaer.relais.desktop.data

import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy

internal data class DesktopReadReceiptCandidateSnapshot(
    val hashes: List<String>,
    val latestReadAtMs: Long,
)

/**
 * JDBC SQLite helpers for Desktop read-receipt matching (scoped by peer conversation when known),
 * monotonic delivered-read cascade, recent/pending candidate lookup, and direct-confirm queue state.
 */
internal object DesktopReadReceiptQueries {

    fun markOutgoingMessagesReadByPeer(
        db: DesktopDatabase,
        peerDestHash: String?,
        wireOrLocalHashes: List<String>,
        readAtMs: Long,
    ): Int = db.withDb { conn ->
        if (wireOrLocalHashes.isEmpty()) return@withDb 0
        val cleanPeer = peerDestHash?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val effectiveReadAt = readAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        var totalUpdated = 0
        var maxMatchedTimestampMs = 0L

        for (rawHash in wireOrLocalHashes) {
            val clean = rawHash.trim()
            if (clean.isEmpty()) continue
            val resolved = conn.prepareStatement("SELECT message_hash FROM message_wire_hashes WHERE wire_hash = ? LIMIT 1").use { ps ->
                ps.setString(1, clean)
                ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else clean }
            }
            if (resolved.isBlank()) continue
            val match = conn.prepareStatement(
                "SELECT conversation_id, outgoing, timestamp_ms, peer_read_at_ms FROM messages WHERE message_hash = ? LIMIT 1",
            ).use { ps ->
                ps.setString(1, resolved)
                ps.executeQuery().use { rs ->
                    if (rs.next()) {
                        MatchRow(rs.getString(1), rs.getInt(2) != 0, rs.getLong(3), rs.getLong(4))
                    } else null
                }
            } ?: continue
            if (!match.outgoing) continue
            if (cleanPeer != null && !match.conversationId.equals(cleanPeer, ignoreCase = true)) continue
            if (match.timestampMs > maxMatchedTimestampMs) maxMatchedTimestampMs = match.timestampMs
            if (match.peerReadAtMs > 0L) continue

            val updated = conn.prepareStatement(
                """
                UPDATE messages
                SET peer_read_at_ms = ?,
                    delivery_state = 'DELIVERED',
                    delivered_at_ms = CASE WHEN delivered_at_ms = 0 THEN ? ELSE delivered_at_ms END
                WHERE message_hash = ? AND outgoing = 1 AND peer_read_at_ms = 0
                """.trimIndent(),
            ).use { ps ->
                ps.setLong(1, effectiveReadAt)
                ps.setLong(2, effectiveReadAt)
                ps.setString(3, resolved)
                ps.executeUpdate()
            }
            if (updated > 0) {
                conn.prepareStatement(
                    "DELETE FROM pending_outbound_queue WHERE message_hash = ? AND target_dest_hash = ? AND reason NOT IN (?, ?)",
                ).use { ps ->
                    ps.setString(1, resolved)
                    ps.setString(2, match.conversationId.lowercase())
                    ps.setString(3, ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT)
                    ps.setString(4, ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM)
                    ps.executeUpdate()
                }
            }
            totalUpdated += updated
        }

        if (cleanPeer != null && maxMatchedTimestampMs > 0L) {
            // Only cascade earlier messages already confirmed DELIVERED;
            // never mark SENT (propagated), SENDING, or FAILED.
            totalUpdated += conn.prepareStatement(
                """
                UPDATE messages
                SET peer_read_at_ms = ?,
                    delivered_at_ms = CASE WHEN delivered_at_ms = 0 THEN ? ELSE delivered_at_ms END
                WHERE conversation_id = ? AND outgoing = 1 AND peer_read_at_ms = 0
                  AND delivery_state = 'DELIVERED' AND timestamp_ms <= ?
                """.trimIndent(),
            ).use { ps ->
                ps.setLong(1, effectiveReadAt)
                ps.setLong(2, effectiveReadAt)
                ps.setString(3, cleanPeer)
                ps.setLong(4, maxMatchedTimestampMs)
                ps.executeUpdate()
            }
        }
        totalUpdated
    }

    fun listRecentReadReceiptCandidates(
        db: DesktopDatabase,
        peerDestHash: String,
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = ReadReceiptDeliveryPolicy.OPPORTUNISTIC_SAFE_BATCH_SIZE,
    ): DesktopReadReceiptCandidateSnapshot = db.withDb { conn ->
        val cleanPeer = peerDestHash.trim().lowercase()
        if (cleanPeer.isBlank() || limit <= 0) return@withDb DesktopReadReceiptCandidateSnapshot(emptyList(), nowMs)
        val cutoffMs = nowMs - ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS
        val rawHashes = ArrayList<String>(limit * 2)
        var latestReadAt = 0L

        conn.prepareStatement(
            """
            SELECT message_hash, created_at_ms
            FROM pending_outbound_queue
            WHERE target_dest_hash = ? AND reason IN (?, ?) AND created_at_ms >= ?
            ORDER BY created_at_ms DESC
            LIMIT ?
            """.trimIndent(),
        ).use { ps ->
            ps.setString(1, cleanPeer)
            ps.setString(2, ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT)
            ps.setString(3, ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM)
            ps.setLong(4, cutoffMs)
            ps.setInt(5, limit)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    rawHashes.add(rs.getString(1))
                    latestReadAt = maxOf(latestReadAt, rs.getLong(2))
                }
            }
        }

        conn.prepareStatement(
            """
            SELECT message_hash, read_at_ms
            FROM messages
            WHERE conversation_id = ? AND outgoing = 0 AND read_at_ms >= ?
            ORDER BY read_at_ms DESC, timestamp_ms DESC
            LIMIT ?
            """.trimIndent(),
        ).use { ps ->
            ps.setString(1, cleanPeer)
            ps.setLong(2, cutoffMs)
            ps.setInt(3, limit)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    rawHashes.add(rs.getString(1))
                    latestReadAt = maxOf(latestReadAt, rs.getLong(2))
                }
            }
        }

        val normalized = ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(rawHashes).take(limit)
        DesktopReadReceiptCandidateSnapshot(normalized, latestReadAt.takeIf { it > 0L } ?: nowMs)
    }

    fun hasPendingReadReceiptsForPeer(db: DesktopDatabase, peerDestHash: String): Boolean = db.withDb { conn ->
        val cleanPeer = peerDestHash.trim().lowercase()
        if (cleanPeer.isBlank()) return@withDb false
        conn.prepareStatement(
            "SELECT 1 FROM pending_outbound_queue WHERE target_dest_hash = ? AND reason IN (?, ?) LIMIT 1",
        ).use { ps ->
            ps.setString(1, cleanPeer)
            ps.setString(2, ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT)
            ps.setString(3, ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM)
            ps.executeQuery().use { rs -> rs.next() }
        }
    }

    fun clearPendingReadReceipts(db: DesktopDatabase, peerDestHash: String, hashes: List<String>) = db.withDb { conn ->
        val cleanPeer = peerDestHash.trim().lowercase()
        if (cleanPeer.isBlank() || hashes.isEmpty()) return@withDb
        conn.prepareStatement("DELETE FROM pending_outbound_queue WHERE queue_id = ?").use { ps ->
            for (h in ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(hashes)) {
                ps.setString(1, ReadReceiptDeliveryPolicy.buildQueueId(cleanPeer, h))
                ps.executeUpdate()
            }
        }
    }

    fun transitionPendingReadReceiptsToDirectConfirm(
        db: DesktopDatabase,
        peerDestHash: String,
        hashes: List<String>,
        nextRetryMs: Long,
    ) = db.withDb { conn ->
        val cleanPeer = peerDestHash.trim().lowercase()
        if (cleanPeer.isBlank() || hashes.isEmpty()) return@withDb
        conn.prepareStatement(
            "UPDATE pending_outbound_queue SET reason = ?, attempts = 1, next_retry_ms = ? WHERE queue_id = ? AND reason = ?",
        ).use { ps ->
            for (h in ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(hashes)) {
                ps.setString(1, ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM)
                ps.setLong(2, nextRetryMs)
                ps.setString(3, ReadReceiptDeliveryPolicy.buildQueueId(cleanPeer, h))
                ps.setString(4, ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT)
                ps.executeUpdate()
            }
        }
    }

    private data class MatchRow(
        val conversationId: String,
        val outgoing: Boolean,
        val timestampMs: Long,
        val peerReadAtMs: Long,
    )
}
