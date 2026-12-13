package fr.sakemaer.relais.features.advanced

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.nomad.NomadNetClient
import fr.sakemaer.relais.features.advanced.domain.AnnounceActionState
import fr.sakemaer.relais.features.advanced.domain.classifyAnnounceAspect
import fr.sakemaer.relais.features.advanced.domain.resolveAnnounceActionState
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Test

class AnnounceClassificationAndUiStateTest {

    @Test
    fun classifyAnnounceAspectDetectsAllKnownReticulumAspects() {
        val id = RnsIdentity.generate()
        try {
            val lxmfDest = RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            val propDest = RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
            val nomadDest = RnsDestination.destinationHash(id, NomadNetClient.APP_NAME, NomadNetClient.ASPECT_NODE)
            val telDest = RnsDestination.destinationHash(id, LxstConstants.APP_NAME, LxstConstants.ASPECT_TELEPHONY)
            val unknownDest = RnsDestination.destinationHash(id, "custom", "sensor")

            assertEquals("lxmf.delivery", classifyAnnounceAspect(id, lxmfDest))
            assertEquals("lxmf.propagation", classifyAnnounceAspect(id, propDest))
            assertEquals("nomadnetwork.node", classifyAnnounceAspect(id, nomadDest))
            assertEquals("lxst.telephony", classifyAnnounceAspect(id, telDest))
            assertEquals("other", classifyAnnounceAspect(id, unknownDest))
        } finally {
            id.wipe()
        }
    }

    @Test
    fun resolveAnnounceActionStateReflectsContactTrustAndActivePropagation() {
        val trusted = setOf("aabbccdd00112233")
        assertEquals(
            AnnounceActionState.ALREADY_CONTACT,
            resolveAnnounceActionState("lxmf.delivery", "AABBCCDD00112233", trusted, ""),
        )
        assertEquals(
            AnnounceActionState.ADD_CONTACT,
            resolveAnnounceActionState("lxmf.delivery", "11223344", trusted, ""),
        )
        assertEquals(
            AnnounceActionState.ACTIVE_PROPAGATION,
            resolveAnnounceActionState("lxmf.propagation", "99887766", trusted, "99887766"),
        )
        assertEquals(
            AnnounceActionState.USE_PROPAGATION,
            resolveAnnounceActionState("lxmf.propagation", "99887766", trusted, "00112233"),
        )
        assertEquals(
            AnnounceActionState.OPEN_NOMADNET,
            resolveAnnounceActionState("nomadnetwork.node", "55667788", trusted, ""),
        )
        assertEquals(
            AnnounceActionState.NONE,
            resolveAnnounceActionState("lxst.telephony", "55667788", trusted, ""),
        )
        assertEquals(
            AnnounceActionState.NONE,
            resolveAnnounceActionState("other", "55667788", trusted, ""),
        )
    }
}
