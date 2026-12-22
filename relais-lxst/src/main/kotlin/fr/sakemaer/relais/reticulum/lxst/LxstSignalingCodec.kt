/*
 * Relais app-specific Kotlin lxst.telephony interoperability implementation (:relais-lxst).
 * Based on LXST - Copyright (c) Mark Qvist (unsigned.io), https://github.com/markqvist/LXST
 * Upstream LXST license: CC BY-NC-ND 4.0 (https://creativecommons.org/licenses/by-nc-nd/4.0/)
 * Strictly non-commercial; excluded from CC BY-NC-SA 4.0 derivative/redistribution grants (see relais-lxst/LICENSE).
 */
package fr.sakemaer.relais.reticulum.lxst

import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack

internal data class DecodedLxstPacket(
    val frames: List<Pair<Int, ByteArray>>,
    val signals: List<Int>,
)

/**
 * Stateless wire codec and pure policy checks for LXST voice/signaling packets.
 */
internal object LxstSignalingCodec {

    fun encodeSignalingPacket(signals: List<Int>): ByteArray =
        MinimalMsgPack.pack(mapOf(LxstConstants.FIELD_SIGNALLING to signals))

    fun encodeAudioFramePacket(codecId: Int, frameBytes: ByteArray): ByteArray {
        val wire = ByteArray(1 + frameBytes.size)
        wire[0] = (codecId and 0xFF).toByte()
        System.arraycopy(frameBytes, 0, wire, 1, frameBytes.size)
        return MinimalMsgPack.pack(mapOf(LxstConstants.FIELD_FRAMES to wire))
    }

    fun decodeInboundPacket(plaintext: ByteArray): DecodedLxstPacket? {
        val unpacked = runCatching { MinimalMsgPack.unpack(plaintext) as? Map<*, *> }.getOrNull() ?: return null
        val frames = ArrayList<Pair<Int, ByteArray>>()
        when (val framesVal = unpacked.getIntKey(LxstConstants.FIELD_FRAMES)) {
            is ByteArray -> extractFrame(framesVal)?.let(frames::add)
            is List<*> -> {
                for (item in framesVal) {
                    if (item is ByteArray) extractFrame(item)?.let(frames::add)
                }
            }
        }
        val signals = when (val sigVal = unpacked.getIntKey(LxstConstants.FIELD_SIGNALLING)) {
            is List<*> -> sigVal.mapNotNull { (it as? Number)?.toInt() }
            is Number -> listOf(sigVal.toInt())
            else -> emptyList()
        }
        return DecodedLxstPacket(frames = frames, signals = signals)
    }

    private fun extractFrame(wireFrame: ByteArray): Pair<Int, ByteArray>? {
        if (wireFrame.size <= 1) return null
        val codecId = wireFrame[0].toInt() and 0xFF
        val body = wireFrame.copyOfRange(1, wireFrame.size)
        return codecId to body
    }

    fun isTransmitAllowed(mode: LxstCallMode, isPttTalking: Boolean): Boolean = when (mode) {
        LxstCallMode.FULL_DUPLEX -> true
        LxstCallMode.HALF_DUPLEX -> isPttTalking
    }

    fun shouldIgnoreInboundSignal(
        isIncoming: Boolean,
        state: LxstCallEngine.CallState,
        sig: Int,
    ): Boolean = isIncoming && state == LxstCallEngine.CallState.INCOMING_RINGING && sig < LxstConstants.PREFERRED_MODE

    fun negotiateIncomingProfile(profileId: Int): Pair<LxstCallProfile, Boolean> {
        val supported = LxstCallProfile.fromId(profileId)
        return if (supported != null) {
            supported to false
        } else {
            LxstCallProfile.fallbackForUnsupportedId(profileId) to true
        }
    }

    private fun Map<*, *>.getIntKey(targetKey: Int): Any? {
        for ((k, v) in entries) {
            if ((k as? Number)?.toInt() == targetKey) return v
        }
        return null
    }
}
