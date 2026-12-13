package fr.sakemaer.relais.features.location

import fr.sakemaer.relais.features.location.domain.model.LiveLocationDuration
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.location.domain.usecase.LiveLocationSessionRepository
import fr.sakemaer.relais.features.location.domain.usecase.ManageLiveLocationSessionUseCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManageLiveLocationSessionUseCaseTest {

    private class FakeLocationRepo : LiveLocationSessionRepository {
        val map = LinkedHashMap<String, LiveLocationSession>()
        override fun listActiveSessions() = map.values.filter { it.active }
        override fun upsertSession(session: LiveLocationSession) {
            map[session.conversationId] = session
        }
        override fun deactivateSession(conversationId: String) {
            map[conversationId]?.let { map[conversationId] = it.copy(active = false) }
        }
    }

    @Test
    fun boundedDurationsExpireWhileUnlimitedPersistsAcrossRestartUntilStopped() {
        val repo = FakeLocationRepo()
        val uc = ManageLiveLocationSessionUseCase(repo)
        val t0 = 1_700_000_000_000L

        val bounded = uc.startSession("alice_hash", false, LiveLocationDuration.FIFTEEN_MIN, t0)
        assertEquals(t0 + 15L * 60_000L, bounded.expiresAtMs)

        val unlimited = uc.startSession("bob_hash", false, LiveLocationDuration.UNLIMITED, t0)
        assertNull(unlimited.expiresAtMs)
        assertTrue(unlimited.isUnlimited)

        // Simulate app kill + reboot 7 days later
        val sevenDaysLater = t0 + 7L * 24 * 60 * 60_000L
        val resumed = uc.activeResumableSessions(sevenDaysLater)
        assertEquals(1, resumed.size)
        assertEquals("bob_hash", resumed.first().conversationId)
        assertFalse(resumed.first().isExpiredAt(sevenDaysLater))

        // Manual stop deactivates unlimited session
        uc.stopSession("bob_hash")
        assertTrue(uc.activeResumableSessions(sevenDaysLater + 1000L).isEmpty())
    }
}
