/*
 * Relais app-specific Kotlin lxst.telephony interoperability implementation (:relais-lxst).
 * Based on LXST - Copyright (c) Mark Qvist (unsigned.io), https://github.com/markqvist/LXST
 * Upstream LXST license: CC BY-NC-ND 4.0 (https://creativecommons.org/licenses/by-nc-nd/4.0/)
 * Strictly non-commercial; excluded from CC BY-NC-SA 4.0 derivative/redistribution grants (see relais-lxst/LICENSE).
 */
package fr.sakemaer.relais.reticulum.lxst

object LxstConstants {
    const val APP_NAME = "lxst"
    const val ASPECT_TELEPHONY = "telephony"

    // LXST 0.6.2 packet map keys
    const val FIELD_SIGNALLING = 0x00
    const val FIELD_FRAMES = 0x01

    // LXST 0.6.2 telephony signalling codes
    const val STATUS_BUSY = 0x00
    const val STATUS_REJECTED = 0x01
    const val STATUS_CALLING = 0x02
    const val STATUS_AVAILABLE = 0x03
    const val STATUS_RINGING = 0x04
    const val STATUS_CONNECTING = 0x05
    const val STATUS_ESTABLISHED = 0x06
    const val PREFERRED_MODE = 0xF0
    const val PREFERRED_PROFILE = 0xFF

    // LXST 0.6.2 profiles and modes
    const val PROFILE_BANDWIDTH_ULTRA_LOW = 0x10
    const val PROFILE_BANDWIDTH_VERY_LOW = 0x20
    const val PROFILE_BANDWIDTH_LOW = 0x30
    const val PROFILE_QUALITY_MEDIUM = 0x40
    const val PROFILE_QUALITY_HIGH = 0x50
    const val PROFILE_QUALITY_MAX = 0x60
    const val PROFILE_LATENCY_ULTRA_LOW = 0x70
    const val PROFILE_LATENCY_LOW = 0x80
    const val PROFILE_STREAM_BALANCED = 0x90
    const val PROFILE_STREAM_HIGH = 0xA0
    const val MODE_FULL_DUPLEX = 0x01
    const val MODE_HALF_DUPLEX = 0x02

    // LXST 0.6.2 codec header bytes
    const val CODEC_RAW = 0x00
    const val CODEC_OPUS = 0x01
    const val CODEC_CODEC2 = 0x02
}

enum class LxstCallProfile(
    val id: Int,
    val shortLabel: String,
    val displayName: String,
    val frameTimeMs: Int,
    val bitrateBps: Int,
    val channels: Int = 1,
) {
    MQ(LxstConstants.PROFILE_QUALITY_MEDIUM, "MQ", "Medium Quality", 60, 8_000, 1),
    HQ(LxstConstants.PROFILE_QUALITY_HIGH, "HQ", "High Quality", 60, 16_000, 1),
    SHQ(LxstConstants.PROFILE_QUALITY_MAX, "SHQ", "Super High Quality", 60, 32_000, 2),
    LL(LxstConstants.PROFILE_LATENCY_LOW, "LL", "Low Latency", 20, 12_000, 1),
    ;

    companion object {
        val DEFAULT: LxstCallProfile = MQ

        fun fromId(id: Int): LxstCallProfile? = entries.firstOrNull { it.id == id }

        fun fallbackForUnsupportedId(id: Int): LxstCallProfile = when (id) {
            LxstConstants.PROFILE_LATENCY_ULTRA_LOW -> LL
            LxstConstants.PROFILE_STREAM_BALANCED,
            LxstConstants.PROFILE_STREAM_HIGH -> SHQ
            else -> MQ
        }
    }
}

enum class LxstCallMode(
    val id: Int,
    val shortLabel: String,
    val displayName: String,
) {
    FULL_DUPLEX(LxstConstants.MODE_FULL_DUPLEX, "FDX", "Full Duplex"),
    HALF_DUPLEX(LxstConstants.MODE_HALF_DUPLEX, "PTT", "Push-to-Talk"),
    ;

    companion object {
        val DEFAULT: LxstCallMode = FULL_DUPLEX

        fun fromId(id: Int): LxstCallMode? = entries.firstOrNull { it.id == id }
    }
}

interface LxstAudioCodec {
    val codecId: Int
    val sampleRateHz: Int
    val frameSamples: Int
    fun encodePcm16(pcm: ShortArray): ByteArray?
    fun decodeToPcm16(encoded: ByteArray): ShortArray?
    fun release()
}

data class LxstCompletedCall(
    val peerIdentityHex: String,
    val incoming: Boolean,
    val answered: Boolean,
    val startedAtMs: Long,
    val answeredAtMs: Long,
    val endedAtMs: Long,
    val reason: String,
    val hasVideo: Boolean = false,
)

internal data class LxstActiveCallSession(
    val peerIdentityHex: String,
    val incoming: Boolean,
    val startedAtMs: Long,
    var answeredAtMs: Long = 0L,
    var hadVideo: Boolean = false,
) {
    fun toCompleted(reason: String, endedAtMs: Long, fallbackPeerHex: String = ""): LxstCompletedCall? {
        val peer = peerIdentityHex.ifBlank { fallbackPeerHex }
        if (peer.isBlank()) return null
        return LxstCompletedCall(
            peerIdentityHex = peer,
            incoming = incoming,
            answered = answeredAtMs > 0L,
            startedAtMs = startedAtMs,
            answeredAtMs = answeredAtMs,
            endedAtMs = endedAtMs,
            reason = reason,
            hasVideo = hadVideo,
        )
    }
}
