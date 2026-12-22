// SPDX-License-Identifier: CC-BY-NC-SA-4.0
// Copyright (c) 2026 Kevin Segaud - Relais non-commercial 1-to-1 video layer (separate from LXST).
package fr.sakemaer.relais.reticulum.lxst.video

import fr.sakemaer.relais.reticulum.rns.RnsLink

/**
 * Pluggable transport abstraction for real-time video frames & RTCP-lite feedback.
 * v1 uses [RnsLinkRtpVideoTransport] over `RnsLink` `CONTEXT_CHANNEL (0x0E)`;
 * v2 can implement an opt-in WebRTC transport behind this exact contract.
 */
interface VideoMediaTransport {
    val kind: VideoTransportKind

    var onFrameReceived: ((EncodedVideoFrame) -> Unit)?
    var onFeedbackReceived: ((VideoFeedbackReport) -> Unit)?
    var onTxCongestionChanged: ((congested: Boolean, avgSendMs: Long) -> Unit)?

    fun start(
        link: RnsLink,
        codec: VideoCodec,
        maxPayloadBytes: Int,
        txScheduler: PriorityCallTxScheduler,
    )

    fun sendFrame(frame: EncodedVideoFrame): Boolean

    fun sendFeedback(feedback: VideoFeedbackReport): Boolean

    fun onInboundChannelMessage(msg: RnsLink.ChannelMessage)

    fun stop()
}
