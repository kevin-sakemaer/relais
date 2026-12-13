package fr.sakemaer.relais.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

class ContactTelemetryDao(private val db: RelaisDatabase) {

    fun upsertSample(
        sampleId: String,
        senderDestHash: String,
        metadataJson: String,
        timestampMs: Long,
    ) {
        val cleanId = sampleId.trim()
        val cleanSender = senderDestHash.trim().lowercase()
        if (cleanId.isBlank() || cleanSender.isBlank() || metadataJson.isBlank()) return
        val encMeta = db.vault.encryptText(metadataJson) ?: metadataJson
        val cv = ContentValues().apply {
            put("sample_id", cleanId)
            put("sender_dest_hash", cleanSender)
            put("enc_metadata_json", encMeta)
            put("timestamp_ms", timestampMs)
        }
        db.writableDatabase.insertWithOnConflict("contact_telemetry_samples", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("telemetry")
    }

    fun listSamplesForSenderSince(
        senderDestHash: String,
        sinceMs: Long,
        limit: Int = 500,
    ): List<Pair<String, Long>> {
        val out = ArrayList<Pair<String, Long>>()
        db.readableDatabase.rawQuery(
            "SELECT enc_metadata_json, timestamp_ms FROM contact_telemetry_samples WHERE sender_dest_hash = ? AND timestamp_ms >= ? ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(senderDestHash.trim().lowercase(), sinceMs.toString(), limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                db.vault.decryptText(c.getString(0))?.takeIf { it.isNotBlank() }?.let { out.add(it to c.getLong(1)) }
            }
        }
        out.reverse()
        return out
    }

    fun getLatestSampleForSender(senderDestHash: String): Pair<String, Long>? {
        db.readableDatabase.rawQuery(
            "SELECT enc_metadata_json, timestamp_ms FROM contact_telemetry_samples WHERE sender_dest_hash = ? ORDER BY timestamp_ms DESC LIMIT 1",
            arrayOf(senderDestHash.trim().lowercase()),
        ).use { c ->
            if (c.moveToFirst()) {
                return db.vault.decryptText(c.getString(0))?.takeIf { it.isNotBlank() }?.let { it to c.getLong(1) }
            }
        }
        return null
    }

    fun deleteSamplesForSender(senderDestHash: String) {
        db.writableDatabase.delete(
            "contact_telemetry_samples",
            "sender_dest_hash = ?",
            arrayOf(senderDestHash.trim().lowercase()),
        )
        db.notifyChanged("telemetry")
    }
}
