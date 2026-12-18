package fr.sakemaer.relais.features.calls

import fr.sakemaer.relais.data.db.CallHistoryRow
import fr.sakemaer.relais.data.db.RelaisDatabaseSchema
import fr.sakemaer.relais.data.mapper.toDomain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CallHistoryVideoMigrationTest {

    @Test
    fun schemaBumpsDbVersionTo10WithNonDestructiveCallHistoryVideoMigration() {
        assertTrue("DB_VERSION must be >= 10", RelaisDatabaseSchema.DB_VERSION >= 10)
        val candidates = listOf(
            File("app/src/main/kotlin/fr/sakemaer/relais/data/db/RelaisDatabaseSchema.kt"),
            File("src/main/kotlin/fr/sakemaer/relais/data/db/RelaisDatabaseSchema.kt"),
        )
        val schemaText = candidates.first { it.isFile }.readText()
        assertTrue(schemaText.contains("has_video INTEGER NOT NULL DEFAULT 0"))
        assertTrue(schemaText.contains("ALTER TABLE call_history ADD COLUMN has_video INTEGER NOT NULL DEFAULT 0"))
    }

    @Test
    fun callHistoryMapperPreservesHasVideoFlag() {
        val videoRow = CallHistoryRow(
            id = 42L,
            peerDestHash = "aa".repeat(16),
            peerIdentityHash = "bb".repeat(16),
            contactLabel = "Alice",
            direction = "OUTGOING",
            startedAtMs = 1_700_000_000_000L,
            durationSec = 95,
            statusReason = "HANGUP",
            isRead = true,
            hasVideo = true,
        )
        val domain = videoRow.toDomain()
        assertTrue(domain.hasVideo)
        assertEquals(95, domain.durationSec)

        val audioRow = videoRow.copy(id = 43L, hasVideo = false)
        assertFalse(audioRow.toDomain().hasVideo)
    }
}
