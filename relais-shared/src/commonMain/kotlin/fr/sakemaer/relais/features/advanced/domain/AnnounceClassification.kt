package fr.sakemaer.relais.features.advanced.domain

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.nomad.NomadNetClient
import fr.sakemaer.relais.reticulum.rns.RnsDestination

enum class AnnounceActionState {
    ADD_CONTACT,
    ALREADY_CONTACT,
    USE_PROPAGATION,
    ACTIVE_PROPAGATION,
    OPEN_NOMADNET,
    NONE,
}

fun classifyAnnounceAspect(identity: RnsIdentity, destinationHash: ByteArray): String = when {
    runCatching {
        RnsDestination.destinationHash(identity, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            .contentEquals(destinationHash)
    }.getOrDefault(false) -> "lxmf.delivery"

    runCatching {
        RnsDestination.destinationHash(identity, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
            .contentEquals(destinationHash)
    }.getOrDefault(false) -> "lxmf.propagation"

    runCatching {
        RnsDestination.destinationHash(identity, NomadNetClient.APP_NAME, NomadNetClient.ASPECT_NODE)
            .contentEquals(destinationHash)
    }.getOrDefault(false) -> "nomadnetwork.node"

    runCatching {
        RnsDestination.destinationHash(identity, LxstConstants.APP_NAME, LxstConstants.ASPECT_TELEPHONY)
            .contentEquals(destinationHash)
    }.getOrDefault(false) -> "lxst.telephony"

    else -> "other"
}

fun resolveAnnounceActionState(
    aspect: String,
    destHash: String,
    trustedDestsLowercase: Set<String>,
    activePropagationHex: String,
): AnnounceActionState {
    val cleanDest = destHash.trim().lowercase()
    return when (aspect) {
        "lxmf.delivery" -> if (cleanDest in trustedDestsLowercase) {
            AnnounceActionState.ALREADY_CONTACT
        } else {
            AnnounceActionState.ADD_CONTACT
        }

        "lxmf.propagation" -> if (cleanDest.isNotEmpty() && cleanDest == activePropagationHex.trim().lowercase()) {
            AnnounceActionState.ACTIVE_PROPAGATION
        } else {
            AnnounceActionState.USE_PROPAGATION
        }

        "nomadnetwork.node" -> AnnounceActionState.OPEN_NOMADNET
        else -> AnnounceActionState.NONE
    }
}
