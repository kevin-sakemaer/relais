/*
 * Relais app-specific Kotlin lxst.telephony interoperability implementation (:relais-lxst).
 * Based on LXST - Copyright (c) Mark Qvist (unsigned.io), https://github.com/markqvist/LXST
 * Upstream LXST license: CC BY-NC-ND 4.0 (https://creativecommons.org/licenses/by-nc-nd/4.0/)
 * Strictly non-commercial; excluded from CC BY-NC-SA 4.0 derivative/redistribution grants (see relais-lxst/LICENSE).
 */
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

        suspend fun awaitPathIfMissing(capMs: Long): Boolean {
            if (transport.pathTable.hasPath(peerTelephonyDestHash16)) return true
            engine.emitLog("Requesting path for telephony dest ${RelaisCryptoPrimitives.toHexLower(peerTelephonyDestHash16).take(12)}…")
            transport.requestPath(peerTelephonyDestHash16)
            var waited = 0L
            while (waited < capMs && !transport.pathTable.hasPath(peerTelephonyDestHash16)) {
                if (!engine.isDialGenerationActive(myGen)) return false
                delay(100L)
                waited += 100L
            }
            return engine.isDialGenerationActive(myGen)
        }

        val hadCachedPathInitially = transport.pathTable.hasPath(peerTelephonyDestHash16)
        if (!awaitPathIfMissing(minOf(establishTimeoutMs, 2_000L))) return false

        var link = RnsLink.createOutbound(transport, peerTelephonyDestHash16, effectivePeerId)
        if (!engine.attachOutboundLink(myGen, link, bindClose = !hadCachedPathInitially)) {
            runCatching { link.close() }
            return false
        }

        engine.emitLog("TX LINKREQUEST -> ${RelaisCryptoPrimitives.toHexLower(peerTelephonyDestHash16).take(12)} (link ${link.linkIdHex.take(8)})")
        var established = link.establish(timeoutMs = establishTimeoutMs)
        if (!established && hadCachedPathInitially && engine.isDialGenerationActive(myGen)) {
            runCatching { link.close() }
            transport.pathTable.invalidatePath(peerTelephonyDestHash16)
            if (!awaitPathIfMissing(minOf(establishTimeoutMs, 3_000L))) return false
            link = RnsLink.createOutbound(transport, peerTelephonyDestHash16, effectivePeerId)
            if (!engine.attachOutboundLink(myGen, link)) {
                runCatching { link.close() }
                return false
            }
            engine.emitLog("Retry TX LINKREQUEST after path invalidation -> link ${link.linkIdHex.take(8)}")
            established = link.establish(timeoutMs = establishTimeoutMs)
        }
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
