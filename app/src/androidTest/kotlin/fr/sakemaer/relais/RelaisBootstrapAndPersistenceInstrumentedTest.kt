package fr.sakemaer.relais

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.data.db.RelaisVault
import fr.sakemaer.relais.data.repository.RelaisLiveLocationSessionRepository
import fr.sakemaer.relais.features.location.domain.model.LiveLocationDuration
import fr.sakemaer.relais.features.location.domain.usecase.ManageLiveLocationSessionUseCase
import fr.sakemaer.relais.service.RelaisNodeService
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RelaisBootstrapAndPersistenceInstrumentedTest {

    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val tempDbName = "relais_test_${UUID.randomUUID()}.db"
    private val storedPaths = ArrayList<String>()

    @After
    fun tearDown() {
        val vault = RelaisVault(ctx)
        storedPaths.forEach { vault.attachments.deleteFile(it) }
        ctx.deleteDatabase(tempDbName)
    }

    @Test
    fun vault_encrypts_text_and_attachments_roundtrip() {
        val vault = RelaisVault(ctx)
        val cipherText = vault.encryptText("relais-secret-payload")
        assertNotNull(cipherText)
        assertEquals("relais-secret-payload", vault.decryptText(cipherText))

        val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val path = vault.attachments.storeBytes("bin", payload)
        assertNotNull(path)
        storedPaths += path!!
        assertArrayEquals(payload, vault.attachments.readBytes(path))
        assertTrue(vault.attachments.deleteFile(path))
    }

    @Test
    fun unlimited_live_location_and_contacts_survive_db_reopen() {
        val vault = RelaisVault(ctx)
        val destHex = "0123456789abcdef0123456789abcdef"

        val db1 = RelaisDatabase(ctx, vault, tempDbName)
        val contacts1 = ContactsAndGroupsDao(db1)
        contacts1.upsertContact(destHex, "Alice", trustState = ContactTrustState.TRUSTED)
        val useCase1 = ManageLiveLocationSessionUseCase(RelaisLiveLocationSessionRepository(NetworkAndCallsDao(db1)))
        val session = useCase1.startSession(destHex, isGroup = false, LiveLocationDuration.UNLIMITED, nowMs = 1_000L)
        assertNull(session.expiresAtMs)
        db1.close()

        val db2 = RelaisDatabase(ctx, vault, tempDbName)
        val restoredContact = ContactsAndGroupsDao(db2).getContact(destHex)
        assertEquals("Alice", restoredContact?.displayName)
        val useCase2 = ManageLiveLocationSessionUseCase(RelaisLiveLocationSessionRepository(NetworkAndCallsDao(db2)))
        val restored = useCase2.activeResumableSessions(nowMs = 999_999_999L)
        assertEquals(1, restored.size)
        assertNull(restored[0].expiresAtMs)
        db2.close()
    }

    @Test
    fun service_action_intents_target_relais_node_service() {
        val intent = Intent(ctx, RelaisNodeService::class.java).apply {
            action = RelaisNodeService.ACTION_START
        }
        assertEquals(RelaisNodeService::class.java.name, intent.component?.className)
        assertEquals(RelaisNodeService.ACTION_START, intent.action)
    }
}
