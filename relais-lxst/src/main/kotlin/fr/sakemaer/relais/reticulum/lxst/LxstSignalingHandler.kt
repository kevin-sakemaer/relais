/*
 * Relais app-specific Kotlin lxst.telephony interoperability implementation (:relais-lxst).
 * Based on LXST - Copyright (c) Mark Qvist (unsigned.io), https://github.com/markqvist/LXST
 * Upstream LXST license: CC BY-NC-ND 4.0 (https://creativecommons.org/licenses/by-nc-nd/4.0/)
 * Strictly non-commercial; excluded from CC BY-NC-SA 4.0 derivative/redistribution grants (see relais-lxst/LICENSE).
 */
package fr.sakemaer.relais.reticulum.lxst

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsLink

/**
 * Processes decoded LXST audio frames and telephony signaling state transitions.
 */
internal object LxstSignalingHandler {

    suspend fun handleLxstPacket(
        engine: LxstCallEngine,
        localIdentity: RnsIdentity,
        link: RnsLink,
        context: Int,
        plaintext: ByteArray,
        isIncoming: Boolean,
    ) {
        if (context != RnsConstants.CONTEXT_NONE) return
        val decoded = LxstSignalingCodec.decodeInboundPacket(plaintext) ?: return

        if (decoded.frames.isNotEmpty()) {
            engine.dispatchDecodedAudioFrames(decoded.frames)
        }
        for (sig in decoded.signals) {
            handleSignaling(engine, localIdentity, link, sig, isIncoming)
        }
    }

    private suspend fun handleSignaling(
        engine: LxstCallEngine,
        localIdentity: RnsIdentity,
        link: RnsLink,
        sig: Int,
        isIncoming: Boolean,
    ) {
        if (!engine.isActiveLink(link)) {
            engine.emitLog("Ignoring signal 0x${sig.toString(16)} on non-active link ${link.linkIdHex.take(8)}")
            return
        }
        if (LxstSignalingCodec.shouldIgnoreInboundSignal(isIncoming, engine.snapshot.value.state, sig)) {
            return
        }

        when {
            sig == LxstConstants.STATUS_BUSY -> {
                engine.emitLog("RX STATUS_BUSY on link ${link.linkIdHex.take(8)}")
                engine.terminateFromRemoteSignal(link, "BUSY")
            }
            sig == LxstConstants.STATUS_REJECTED -> {
                engine.emitLog("RX STATUS_REJECTED on link ${link.linkIdHex.take(8)}")
                engine.terminateFromRemoteSignal(link, "REJECTED")
            }
            sig == LxstConstants.STATUS_AVAILABLE && !isIncoming -> {
                engine.emitLog("RX STATUS_AVAILABLE -> TX LINKIDENTIFY")
                engine.onRemoteAvailable(link)
                val idOk = link.identify(localIdentity)
                engine.emitLog("TX LINKIDENTIFY ok=$idOk")
            }
            sig == LxstConstants.STATUS_RINGING && !isIncoming -> {
                val (chosenProfile, chosenMode) = engine.onRemoteRinging(link)
                engine.emitLog("RX STATUS_RINGING -> TX PREFERRED_PROFILE=${chosenProfile.shortLabel} MODE=${chosenMode.shortLabel}")
                engine.sendSignaling(
                    link,
                    listOf(
                        LxstConstants.PREFERRED_PROFILE + chosenProfile.id,
                        LxstConstants.PREFERRED_MODE + chosenMode.id,
                    ),
                )
            }
            sig == LxstConstants.STATUS_CONNECTING && !isIncoming -> {
                engine.emitLog("RX STATUS_CONNECTING -> TX STATUS_ESTABLISHED")
                engine.onRemoteConnecting(link)
                engine.sendSignaling(link, listOf(LxstConstants.STATUS_ESTABLISHED))
            }
            sig == LxstConstants.STATUS_ESTABLISHED && !isIncoming -> {
                engine.activateOutboundCallOnEstablished(link)
            }
            sig >= LxstConstants.PREFERRED_PROFILE -> {
                val profileId = sig - LxstConstants.PREFERRED_PROFILE
                val (profile, needsFallbackReply) = LxstSignalingCodec.negotiateIncomingProfile(profileId)
                if (!needsFallbackReply) {
                    engine.emitLog("RX PREFERRED_PROFILE=0x${profileId.toString(16)} (${profile.shortLabel})")
                } else {
                    engine.emitLog("RX unsupported PREFERRED_PROFILE=0x${profileId.toString(16)} -> negotiating ${profile.shortLabel}")
                }
                engine.applyInboundProfile(link, profile)
                if (needsFallbackReply && link.state == RnsLink.State.ACTIVE) {
                    engine.sendSignaling(link, listOf(LxstConstants.PREFERRED_PROFILE + profile.id))
                }
            }
            sig >= LxstConstants.PREFERRED_MODE -> {
                val modeId = sig - LxstConstants.PREFERRED_MODE
                val mode = LxstCallMode.fromId(modeId)
                if (mode != null) {
                    engine.emitLog("RX PREFERRED_MODE=0x${modeId.toString(16)} (${mode.shortLabel})")
                    engine.applyInboundMode(link, mode)
                } else {
                    engine.emitLog("RX unknown PREFERRED_MODE=0x${modeId.toString(16)}")
                }
            }
        }
    }
}
