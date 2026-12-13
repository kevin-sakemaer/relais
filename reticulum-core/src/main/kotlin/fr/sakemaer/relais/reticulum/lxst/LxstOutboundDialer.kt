package fr.sakemaer.relais.reticulum.lxst

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.delay

/**
 * Outbound call setup, path discovery, link establishment, and signaling/ring timeout controller.
 */
internal object LxstOutboundDialer {

    suspend fun startOutboundCall(
        engine: LxstCallEngine,
        transport: RnsTransport,
        peerTelephonyDestHash16: ByteArray,
        peerIdentityHint: RnsIdentity?,
        establishTimeoutMs: Long,
        signalingTimeoutMs: Long,
        ringTimeoutMs: Long,
    ): Boolean {
        val peerHex = peerIdentityHint?.hexHash ?: RelaisCryptoPrimitives.toHexLower(peerTelephonyDestHash16)
        val myGen = engine.beginOrResumeOutboundDial(peerHex) ?: return false

        if (peerIdentityHint != null) {
            transport.pathTable.rememberIdentity(peerTelephonyDestHash16, peerIdentityHint)
        }
        val effectivePeerId = peerIdentityHint ?: transport.pathTable.recallIdentity(peerTelephonyDestHash16)

        if (!transport.pathTable.hasPath(peerTelephonyDestHash16)) {
            engine.emitLog("Requesting path for telephony dest ${RelaisCryptoPrimitives.toHexLower(peerTelephonyDestHash16).take(12)}…")
            transport.requestPath(peerTelephonyDestHash16)
            var waited = 0L
            while (waited < 1_200L && !transport.pathTable.hasPath(peerTelephonyDestHash16)) {
                if (!engine.isDialGenerationActive(myGen)) return false
                delay(150L)
                waited += 150L
            }
        }

        val link = RnsLink.createOutbound(transport, peerTelephonyDestHash16, effectivePeerId)
        if (!engine.attachOutboundLink(myGen, link)) {
            runCatching { link.close() }
            return false
        }

        engine.emitLog("TX LINKREQUEST -> ${RelaisCryptoPrimitives.toHexLower(peerTelephonyDestHash16).take(12)} (link ${link.linkIdHex.take(8)})")
        val established = link.establish(timeoutMs = establishTimeoutMs)
        if (!established || !engine.markOutboundLinkEstablished(myGen, link)) {
            engine.emitLog("Link ${link.linkIdHex.take(8)} failed to establish or cancelled (established=$established)")
            engine.failOutboundEstablish(myGen, link, peerHex)
            runCatching { link.close() }
            return false
        }

        engine.emitLog("Link ${link.linkIdHex.take(8)} ACTIVE (rtt=${link.rttSeconds}s) -> waiting for STATUS_AVAILABLE")
        val timeoutJob = transport.launchLinkTask {
            delay(signalingTimeoutMs)
            if (engine.isOutboundSignalingTimedOut(myGen, link)) {
                engine.emitLog("Outbound signaling timeout on link ${link.linkIdHex.take(8)} -> NO RESPONSE")
                engine.hangup("NO RESPONSE")
                return@launchLinkTask
            }
            val remainingRingMs = (ringTimeoutMs - signalingTimeoutMs).coerceAtLeast(1_000L)
            delay(remainingRingMs)
            if (engine.isOutboundRingTimedOut(myGen, link)) {
                engine.emitLog("Outbound ring timeout on link ${link.linkIdHex.take(8)} -> NO ANSWER")
                engine.hangup("NO ANSWER")
            }
        }
        engine.setOutboundTimeoutJob(timeoutJob)
        return true
    }
}
