/*
 * Relais app-specific Kotlin lxst.telephony interoperability implementation (:relais-lxst).
 * Based on LXST - Copyright (c) Mark Qvist (unsigned.io), https://github.com/markqvist/LXST
 * Upstream LXST license: CC BY-NC-ND 4.0 (https://creativecommons.org/licenses/by-nc-nd/4.0/)
 * Strictly non-commercial; excluded from CC BY-NC-SA 4.0 derivative/redistribution grants (see relais-lxst/LICENSE).
 */
package fr.sakemaer.relais.reticulum.lxst

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport

/**
 * Attaches inbound `lxst.telephony` [RnsLink] sessions, enforces the Contact Firewall,
 * and signals availability or incoming ringing to the remote caller.
 */
internal object LxstInboundAcceptor {

    fun attachIncomingLink(
        engine: LxstCallEngine,
        transport: RnsTransport,
        link: RnsLink,
        isPeerAllowed: (callerIdentityHashHex: String) -> Boolean,
    ) {
        engine.bindLinkCallbacks(link, isIncoming = true)
        var establishedHandled = false
        val handleEstablished: suspend () -> Unit = established@{
            if (engine.isLineBusyFor(link)) {
                engine.emitLog("Inbound link ${link.linkIdHex.take(8)} rejected: BUSY")
                engine.sendSignaling(link, listOf(LxstConstants.STATUS_BUSY))
                link.close()
                return@established
            }
            engine.emitLog("Inbound link ${link.linkIdHex.take(8)} active -> TX STATUS_AVAILABLE")
            engine.sendSignaling(link, listOf(LxstConstants.STATUS_AVAILABLE))
        }
        link.onEstablished = {
            if (!establishedHandled) {
                establishedHandled = true
                handleEstablished()
            }
        }
        link.onRemoteIdentified = identified@{ peerId ->
            val peerHex = RelaisCryptoPrimitives.toHexLower(peerId.identityHash)
            if (!isPeerAllowed(peerHex)) {
                engine.emitLog("Inbound caller ${peerHex.take(12)} blocked by firewall -> TX STATUS_BUSY")
                engine.sendSignaling(link, listOf(LxstConstants.STATUS_BUSY))
                link.close()
                return@identified
            }
            val claimed = engine.tryClaimIncomingCall(link, peerHex)
            if (!claimed) {
                engine.notifyMissedBusyCall(peerHex)
                engine.emitLog("Inbound caller ${peerHex.take(12)} arrived while busy -> TX STATUS_BUSY")
                engine.sendSignaling(link, listOf(LxstConstants.STATUS_BUSY))
                link.close()
            } else {
                engine.emitLog("Inbound caller ${peerHex.take(12)} allowed -> TX STATUS_RINGING")
                engine.sendSignaling(link, listOf(LxstConstants.STATUS_RINGING))
            }
        }
        if (link.state == RnsLink.State.ACTIVE && !establishedHandled) {
            establishedHandled = true
            transport.launchLinkTask { handleEstablished() }
        }
    }
}
