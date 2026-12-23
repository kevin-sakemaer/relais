package fr.sakemaer.relais.data.db

import android.content.ContentValues
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy

internal data class ReadReceiptCandidateSnapshot(
    val hashes: List<String>,
    val latestReadAtMs: Long,
)

/**
 * SQLite helpers for monotonic delivered-read cascade, recent/pending read-receipt
 * candidate lookup, and direct-confirmation queue transitions.
 */
internal object MessagesReadReceiptQueries {

    fun cascadeEarlierDeliveredRead(
        db: RelaisDatabase,
        cleanPeer: String,
        maxMatchedTimestampMs: Long,
        effectiveReadAt: Long,
    ): Int {
        if (maxMatchedTimestampMs <= 0L) return 0
        // Only cascade earlier messages already confirmed DELIVERED / SENT_DIRECT;
        // never mark SENT_RELAY (propagated), SENDING, QUEUED_WAITING_ONLINE, or FAILED.
        val stmt = db.writableDatabase.compileStatement(
            """
            UPDATE messages
            SET peer_read_at_ms = ?,
                delivered_at_ms = CASE WHEN delivered_at_ms = 0 THEN ? ELSE delivered_at_ms END
            WHERE conversation_id = ? AND outgoing = 1 AND peer_read_at_ms = 0
              AND timestamp_ms <= ?
              AND delivery_state IN ('DELIVERED', 'SENT_DIRECT')
            """.trimIndent(),
        )
        return stmt.use {
            it.bindLong(1, effectiveReadAt)
            it.bindLong(2, effectiveReadAt)
            it.bindString(3, cleanPeer)
            it.bindLong(4, maxMatchedTimestampMs)
            it.executeUpdateDelete()
        }
    }

    fun listRecentReadReceiptCandidates(
        db: RelaisDatabase,
        peerDestHash: String,
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = ReadReceiptDeliveryPolicy.OPPORTUNISTIC_SAFE_BATCH_SIZE,
    ): ReadReceiptCandidateSnapshot {
        val cleanPeer = peerDestHash.trim().lowercase()
        if (cleanPeer.isBlank() || limit <= 0) return ReadReceiptCandidateSnapshot(emptyList(), nowMs)
        val cutoffMs = nowMs - ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS
        val rawHashes = ArrayList<String>(limit * 2)
        var latestReadAt = 0L

        db.readableDatabase.rawQuery(
            """
            SELECT message_hash, created_at_ms
            FROM pending_outbound_queue
            WHERE target_dest_hash = ? AND reason IN (?, ?) AND created_at_ms >= ?
            ORDER BY created_at_ms DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(
                cleanPeer,
                ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT,
                ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM,
                cutoffMs.toString(),
                limit.toString(),
            ),
        ).use { c ->
            while (c.moveToNext()) {
                rawHashes.add(c.getString(0))
                latestReadAt = maxOf(latestReadAt, c.getLong(1))
            }
        }

        db.readableDatabase.rawQuery(
            """
            SELECT message_hash, read_at_ms
            FROM messages
            WHERE conversation_id = ? AND outgoing = 0 AND read_at_ms >= ?
            ORDER BY read_at_ms DESC, timestamp_ms DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(cleanPeer, cutoffMs.toString(), limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                rawHashes.add(c.getString(0))
                latestReadAt = maxOf(latestReadAt, c.getLong(1))
            }
        }

        val normalized = ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(rawHashes).take(limit)
        return ReadReceiptCandidateSnapshot(
            hashes = normalized,
            latestReadAtMs = latestReadAt.takeIf { it > 0L } ?: nowMs,
        )
    }

    fun hasPendingReadReceiptsForPeer(db: RelaisDatabase, peerDestHash: String): Boolean {
        val cleanPeer = peerDestHash.trim().lowercase()
        if (cleanPeer.isBlank()) return false
        db.readableDatabase.rawQuery(
            "SELECT 1 FROM pending_outbound_queue WHERE target_dest_hash = ? AND reason IN (?, ?) LIMIT 1",
            arrayOf(
                cleanPeer,
                ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT,
                ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM,
            ),
        ).use { c -> return c.moveToFirst() }
    }

    fun clearPendingReadReceipts(db: RelaisDatabase, peerDestHash: String, hashes: List<String>) {
        val cleanPeer = peerDestHash.trim().lowercase()
        if (cleanPeer.isBlank() || hashes.isEmpty()) return
        for (h in ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(hashes)) {
            db.writableDatabase.delete(
                "pending_outbound_queue",
                "queue_id = ?",
                arrayOf(ReadReceiptDeliveryPolicy.buildQueueId(cleanPeer, h)),
            )
        }
    }

    fun transitionPendingReadReceiptsToDirectConfirm(
        db: RelaisDatabase,
        peerDestHash: String,
        hashes: List<String>,
        nextRetryMs: Long,
    ) {
        val cleanPeer = peerDestHash.trim().lowercase()
        if (cleanPeer.isBlank() || hashes.isEmpty()) return
        val cv = ContentValues().apply {
            put("reason", ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM)
            put("attempts", 1)
            put("next_retry_ms", nextRetryMs)
        }
        for (h in ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(hashes)) {
            db.writableDatabase.update(
                "pending_outbound_queue",
                cv,
                "queue_id = ? AND reason = ?",
                arrayOf(
                    ReadReceiptDeliveryPolicy.buildQueueId(cleanPeer, h),
                    ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT,
                ),
            )
        }
    }
}
