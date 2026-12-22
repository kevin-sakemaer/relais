// SPDX-License-Identifier: CC-BY-NC-SA-4.0
// Copyright (c) 2026 Kevin Segaud - Relais non-commercial 1-to-1 video layer (separate from LXST).
package fr.sakemaer.relais.reticulum.lxst.video

import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import java.nio.ByteBuffer

/**
 * Wire codecs for `MSG_VIDEO_CONTROL (0x5210)` MsgPack messages and
 * `MSG_VIDEO_FEEDBACK (0x5212)` 12-byte compact binary RTCP-lite reports.
 */
object VideoControlCodec {

    private const val KEY_TYPE = 0x00
    private const val KEY_CODECS = 0x01
    private const val KEY_TRANSPORTS = 0x02
    private const val KEY_VIDEO_REQUESTED = 0x03
    private const val KEY_PROFILE_ID = 0x04
    private const val KEY_MAX_PAYLOAD = 0x05
    private const val KEY_SENDING_VIDEO = 0x06
    private const val KEY_CAMERA_MUTED = 0x07
    private const val KEY_ROTATION_DEG = 0x08
    private const val KEY_SELECTED_CODEC = 0x09
    private const val KEY_SELECTED_TRANSPORT = 0x0A
    private const val KEY_SIGNAL_PAYLOAD = 0x0B

    const val FEEDBACK_BYTES = 12
    private const val FLAG_PLI = 0x01

    fun encodeControl(msg: VideoControlMessage): ByteArray {
        val map = when (msg) {
            is VideoControlMessage.Offer -> mapOf(
                KEY_TYPE to VideoProtocolConstants.CTRL_OFFER,
                KEY_CODECS to msg.codecs.map { it.id },
                KEY_TRANSPORTS to msg.transports.map { it.id },
                KEY_VIDEO_REQUESTED to msg.initialVideoRequested,
                KEY_PROFILE_ID to msg.maxProfileId,
                KEY_MAX_PAYLOAD to msg.maxPayloadBytes,
            )
            is VideoControlMessage.Answer -> mapOf(
                KEY_TYPE to VideoProtocolConstants.CTRL_ANSWER,
                KEY_SELECTED_CODEC to (msg.selectedCodec?.id ?: 0),
                KEY_SELECTED_TRANSPORT to msg.selectedTransport.id,
                KEY_VIDEO_REQUESTED to msg.videoAccepted,
                KEY_PROFILE_ID to msg.profileId,
            )
            is VideoControlMessage.State -> mapOf(
                KEY_TYPE to VideoProtocolConstants.CTRL_STATE,
                KEY_SENDING_VIDEO to msg.sendingVideo,
                KEY_CAMERA_MUTED to msg.cameraMuted,
                KEY_ROTATION_DEG to msg.rotationDeg,
                KEY_PROFILE_ID to msg.profileId,
            )
            is VideoControlMessage.TransportSignal -> mapOf(
                KEY_TYPE to VideoProtocolConstants.CTRL_TRANSPORT_SIGNAL,
                KEY_SELECTED_TRANSPORT to msg.transport.id,
                KEY_SIGNAL_PAYLOAD to msg.payload,
            )
        }
        return MinimalMsgPack.pack(map)
    }

    fun decodeControl(bytes: ByteArray): VideoControlMessage? {
        val map = runCatching { MinimalMsgPack.unpack(bytes) as? Map<*, *> }.getOrNull() ?: return null
        val type = map.intVal(KEY_TYPE) ?: return null
        return when (type) {
            VideoProtocolConstants.CTRL_OFFER -> {
                val codecs = (map.rawVal(KEY_CODECS) as? List<*>)
                    ?.mapNotNull { (it as? Number)?.toInt()?.let(VideoCodec::fromId) }
                    ?: emptyList()
                val transports = (map.rawVal(KEY_TRANSPORTS) as? List<*>)
                    ?.mapNotNull { (it as? Number)?.toInt()?.let(VideoTransportKind::fromId) }
                    ?: listOf(VideoTransportKind.RNS_LINK_RTP)
                VideoControlMessage.Offer(
                    codecs = codecs,
                    transports = transports,
                    initialVideoRequested = map.boolVal(KEY_VIDEO_REQUESTED) ?: false,
                    maxProfileId = map.intVal(KEY_PROFILE_ID) ?: VideoCallProfile.DEFAULT.id,
                    maxPayloadBytes = map.intVal(KEY_MAX_PAYLOAD) ?: 1024,
                )
            }
            VideoProtocolConstants.CTRL_ANSWER -> {
                val codecId = map.intVal(KEY_SELECTED_CODEC) ?: 0
                val transport = map.intVal(KEY_SELECTED_TRANSPORT)?.let(VideoTransportKind::fromId)
                    ?: VideoTransportKind.RNS_LINK_RTP
                VideoControlMessage.Answer(
                    selectedCodec = if (codecId > 0) VideoCodec.fromId(codecId) else null,
                    selectedTransport = transport,
                    videoAccepted = map.boolVal(KEY_VIDEO_REQUESTED) ?: false,
                    profileId = map.intVal(KEY_PROFILE_ID) ?: VideoCallProfile.DEFAULT.id,
                )
            }
            VideoProtocolConstants.CTRL_STATE -> VideoControlMessage.State(
                sendingVideo = map.boolVal(KEY_SENDING_VIDEO) ?: false,
                cameraMuted = map.boolVal(KEY_CAMERA_MUTED) ?: false,
                rotationDeg = map.intVal(KEY_ROTATION_DEG) ?: 0,
                profileId = map.intVal(KEY_PROFILE_ID) ?: VideoCallProfile.DEFAULT.id,
            )
            VideoProtocolConstants.CTRL_TRANSPORT_SIGNAL -> {
                val transport = map.intVal(KEY_SELECTED_TRANSPORT)?.let(VideoTransportKind::fromId) ?: return null
                val payload = map.rawVal(KEY_SIGNAL_PAYLOAD) as? ByteArray ?: return null
                VideoControlMessage.TransportSignal(transport = transport, payload = payload)
            }
            else -> null
        }
    }

    fun encodeFeedback(report: VideoFeedbackReport): ByteArray =
        ByteBuffer.allocate(FEEDBACK_BYTES).apply {
            putShort((if (report.requestKeyFrame) FLAG_PLI else 0).toShort())
            putShort(report.lossPermille.coerceIn(0, 1000).toShort())
            putShort(report.receiverRttMs.coerceIn(0, 65_535).toShort())
            putShort(report.suggestedBitrateKbps.coerceIn(0, 65_535).toShort())
            putInt((report.lastAudioTsMs and 0xFFFF_FFFFL).toInt())
        }.array()

    fun decodeFeedback(bytes: ByteArray): VideoFeedbackReport? {
        if (bytes.size < FEEDBACK_BYTES) return null
        val bb = ByteBuffer.wrap(bytes)
        val flags = bb.short.toInt() and 0xFFFF
        val loss = bb.short.toInt() and 0xFFFF
        val rtt = bb.short.toInt() and 0xFFFF
        val kbps = bb.short.toInt() and 0xFFFF
        val audioTs = bb.int.toLong() and 0xFFFF_FFFFL
        return VideoFeedbackReport(
            requestKeyFrame = (flags and FLAG_PLI) != 0,
            lossPermille = loss.coerceIn(0, 1000),
            receiverRttMs = rtt,
            suggestedBitrateKbps = kbps,
            lastAudioTsMs = audioTs,
        )
    }

    private fun Map<*, *>.rawVal(key: Int): Any? {
        for ((k, v) in entries) {
            if ((k as? Number)?.toInt() == key) return v
        }
        return null
    }

    private fun Map<*, *>.intVal(key: Int): Int? = (rawVal(key) as? Number)?.toInt()
    private fun Map<*, *>.boolVal(key: Int): Boolean? = rawVal(key) as? Boolean
}
