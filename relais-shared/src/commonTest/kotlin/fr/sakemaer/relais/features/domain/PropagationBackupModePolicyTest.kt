package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.messaging.domain.usecase.PropagationNodeSelectionPolicy
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PropagationBackupModePolicyTest {

    @Test
    fun shouldUseBackupNodesIsEnabledForAutoAndDisabledForManual() {
        assertTrue(PropagationNodeSelectionPolicy.shouldUseBackupNodes("auto"))
        assertTrue(PropagationNodeSelectionPolicy.shouldUseBackupNodes(" AUTO "))
        assertTrue(PropagationNodeSelectionPolicy.shouldUseBackupNodes(""))
        assertFalse(PropagationNodeSelectionPolicy.shouldUseBackupNodes("manual"))
        assertFalse(PropagationNodeSelectionPolicy.shouldUseBackupNodes(" MANUAL "))
    }
}
