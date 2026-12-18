package fr.sakemaer.relais.data.db

import android.content.ContentValues
import android.util.Log
import fr.sakemaer.relais.reticulum.security.EnvelopeTextVault
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One-time non-destructive background migrator that upgrades legacy per-row Keystore
 * ciphertext (`BLKRNSV1:` / `BLKRNSL1:`) in `messages` and `contact_telemetry_samples`
 * to fast hardware-wrapped AES-256-GCM envelope ciphertext (`RELTXT1:`).
 *
 * Never touches `local_identity` and never emits UI table invalidations while migrating.
 */
object RelaisVaultTextMigrator {

    private const val TAG = "RelaisVaultMigrate"
    private const val BATCH_SIZE = 25
    private const val BATCH_PAUSE_MS = 15L
    private val running = AtomicBoolean(false)

    fun migrateLegacyRows(db: RelaisDatabase): Pair<Int, Int> {
        if (!running.compareAndSet(false, true)) return 0 to 0
        try {
            if (!db.vault.isUserUnlocked() || !db.vault.textEnvelope.isEnvelopeReady()) return 0 to 0
            val migratedMessages = migrateMessages(db)
            val migratedTelemetry = migrateTelemetry(db)
            if (migratedMessages > 0 || migratedTelemetry > 0) {
                Log.i(TAG, "Migrated legacy Keystore text rows -> RELTXT1 messages=$migratedMessages telemetry=$migratedTelemetry")
            }
            return migratedMessages to migratedTelemetry
        } finally {
            running.set(false)
        }
    }

    private fun migrateMessages(db: RelaisDatabase): Int {
        var total = 0
        while (db.vault.isUserUnlocked()) {
            val batch = ArrayList<Array<String>>(BATCH_SIZE)
            db.readableDatabase.rawQuery(
                """
                SELECT message_hash, enc_body, enc_metadata_json, enc_reply_quote
                FROM messages
                WHERE enc_body LIKE 'BLKRNS%' OR enc_metadata_json LIKE 'BLKRNS%' OR enc_reply_quote LIKE 'BLKRNS%'
                ORDER BY timestamp_ms DESC LIMIT $BATCH_SIZE
                """.trimIndent(),
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    batch.add(arrayOf(c.getString(0), c.getString(1), c.getString(2), c.getString(3)))
                }
            }
            if (batch.isEmpty()) break

            val wdb = db.writableDatabase
            var updatedInBatch = 0
            wdb.beginTransaction()
            try {
                for (row in batch) {
                    val cv = ContentValues()
                    reencryptColumn(db.vault, "enc_body", row[1], cv)
                    reencryptColumn(db.vault, "enc_metadata_json", row[2], cv)
                    reencryptColumn(db.vault, "enc_reply_quote", row[3], cv)
                    if (cv.size() > 0) {
                        updatedInBatch += wdb.update("messages", cv, "message_hash = ?", arrayOf(row[0]))
                    }
                }
                wdb.setTransactionSuccessful()
            } finally {
                wdb.endTransaction()
            }
            if (updatedInBatch == 0) break
            total += updatedInBatch
            runCatching { Thread.sleep(BATCH_PAUSE_MS) }
        }
        return total
    }

    private fun migrateTelemetry(db: RelaisDatabase): Int {
        var total = 0
        while (db.vault.isUserUnlocked()) {
            val batch = ArrayList<Pair<String, String>>(BATCH_SIZE)
            db.readableDatabase.rawQuery(
                """
                SELECT sample_id, enc_metadata_json
                FROM contact_telemetry_samples
                WHERE enc_metadata_json LIKE 'BLKRNS%'
                ORDER BY timestamp_ms DESC LIMIT $BATCH_SIZE
                """.trimIndent(),
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    batch.add(c.getString(0) to c.getString(1))
                }
            }
            if (batch.isEmpty()) break

            val wdb = db.writableDatabase
            var updatedInBatch = 0
            wdb.beginTransaction()
            try {
                for ((sampleId, encMeta) in batch) {
                    val cv = ContentValues()
                    reencryptColumn(db.vault, "enc_metadata_json", encMeta, cv)
                    if (cv.size() > 0) {
                        updatedInBatch += wdb.update("contact_telemetry_samples", cv, "sample_id = ?", arrayOf(sampleId))
                    }
                }
                wdb.setTransactionSuccessful()
            } finally {
                wdb.endTransaction()
            }
            if (updatedInBatch == 0) break
            total += updatedInBatch
            runCatching { Thread.sleep(BATCH_PAUSE_MS) }
        }
        return total
    }

    private fun reencryptColumn(vault: RelaisVault, col: String, rawValue: String, cv: ContentValues) {
        if (!EnvelopeTextVault.isLegacyKeystoreCiphertext(rawValue)) return
        val plain = vault.decryptText(rawValue) ?: return
        val wrapped = vault.textEnvelope.encryptWithEnvelopeOnly(plain) ?: return
        if (wrapped.startsWith(EnvelopeTextVault.ENVELOPE_PREFIX) || wrapped.isEmpty()) {
            cv.put(col, wrapped)
        }
    }
}
