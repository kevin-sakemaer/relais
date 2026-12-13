package fr.sakemaer.relais.features.calls

import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.features.privacy.domain.model.InboundCallDecision
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.features.privacy.domain.policy.InboundTrustPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CallPolicyAndHistoryTest {

    @Test
    fun unknown_caller_silently_dropped_when_allowUnknownCalls_is_off() {
        val off = PrivacySettings(allowUnknownMessages = false, allowUnknownCalls = false)
        assertEquals(
            InboundCallDecision.DROP_SILENTLY,
            InboundTrustPolicy.evaluateIncomingCall(null, off),
        )
        assertEquals(
            InboundCallDecision.DROP_SILENTLY,
            InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.REQUEST_PENDING, off),
        )
    }

    @Test
    fun unknown_caller_rings_with_warning_only_when_allowUnknownCalls_is_on() {
        val on = PrivacySettings(allowUnknownMessages = false, allowUnknownCalls = true)
        assertEquals(
            InboundCallDecision.RING_UNKNOWN,
            InboundTrustPolicy.evaluateIncomingCall(null, on),
        )
        assertEquals(
            InboundCallDecision.RING_UNKNOWN,
            InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.REQUEST_PENDING, on),
        )
    }

    @Test
    fun blocked_caller_never_rings_even_when_allowUnknownCalls_is_on() {
        val on = PrivacySettings(allowUnknownMessages = true, allowUnknownCalls = true)
        assertEquals(
            InboundCallDecision.DROP_SILENTLY,
            InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.BLOCKED, on),
        )
    }

    @Test
    fun trusted_contact_always_rings_as_contact() {
        val off = PrivacySettings(allowUnknownMessages = false, allowUnknownCalls = false)
        assertEquals(
            InboundCallDecision.RING_CONTACT,
            InboundTrustPolicy.evaluateIncomingCall(TrustVerdict.TRUSTED, off),
        )
    }

    @Test
    fun lxst_call_modes_and_profiles_resolve_cleanly() {
        assertEquals(LxstCallMode.FULL_DUPLEX, LxstCallMode.fromId(LxstCallMode.FULL_DUPLEX.id))
        assertEquals(LxstCallMode.HALF_DUPLEX, LxstCallMode.fromId(LxstCallMode.HALF_DUPLEX.id))
        assertNotNull(LxstCallProfile.DEFAULT)
    }

    @Test
    fun callHistoryRecordPolicyCoversDirectionReadStateDurationAndLabels() {
        assertEquals(CallHistoryRecordPolicy.DIR_OUTGOING, CallHistoryRecordPolicy.resolveDirection(incoming = false, answered = false))
        assertEquals(CallHistoryRecordPolicy.DIR_OUTGOING, CallHistoryRecordPolicy.resolveDirection(incoming = false, answered = true))
        assertEquals(CallHistoryRecordPolicy.DIR_INCOMING, CallHistoryRecordPolicy.resolveDirection(incoming = true, answered = true))
        assertEquals(CallHistoryRecordPolicy.DIR_MISSED, CallHistoryRecordPolicy.resolveDirection(incoming = true, answered = false))

        assertTrue(CallHistoryRecordPolicy.isInitiallyRead(CallHistoryRecordPolicy.DIR_OUTGOING))
        assertTrue(CallHistoryRecordPolicy.isInitiallyRead(CallHistoryRecordPolicy.DIR_INCOMING))
        assertFalse(CallHistoryRecordPolicy.isInitiallyRead(CallHistoryRecordPolicy.DIR_MISSED))

        assertEquals(0, CallHistoryRecordPolicy.resolveDurationSec(answered = false, answeredAtMs = 1_000L, endedAtMs = 5_000L))
        assertEquals(0, CallHistoryRecordPolicy.resolveDurationSec(answered = true, answeredAtMs = 0L, endedAtMs = 5_000L))
        assertEquals(0, CallHistoryRecordPolicy.resolveDurationSec(answered = true, answeredAtMs = 5_000L, endedAtMs = 4_000L))
        assertEquals(1, CallHistoryRecordPolicy.resolveDurationSec(answered = true, answeredAtMs = 5_000L, endedAtMs = 5_200L))
        assertEquals(12, CallHistoryRecordPolicy.resolveDurationSec(answered = true, answeredAtMs = 10_000L, endedAtMs = 22_400L))

        assertEquals("Alice", CallHistoryRecordPolicy.resolveDisplayLabel(" Alice ", "11223344", "aabbccdd"))
        assertEquals("11223344", CallHistoryRecordPolicy.resolveDisplayLabel("   ", "1122334455667788", "aabbccdd"))
        assertEquals("aabbccdd", CallHistoryRecordPolicy.resolveDisplayLabel(null, "  ", "aabbccdd11223344"))
    }

    @Test
    fun callCoordinatorPersistsHistoryFromDeterministicEngineCallbackNotConflatedStateFlow() {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !(File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile)) {
            dir = dir.parentFile
        }
        val root = dir ?: error("Unable to locate repo root")
        val src = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/calls/data/RelaisCallCoordinator.kt").readText()

        assertTrue(src.contains("engine.onCallCompleted ="))
        assertTrue(src.contains("persistCallRecord(completed)"))
        assertTrue(src.contains("CallHistoryRecordPolicy.resolveDirection"))
        assertTrue(src.contains("identityHash.equals(peerIdHex, ignoreCase = true)"))
    }
}
