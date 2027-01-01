package com.vayunmathur.communicate.data.whatsapp.call

import android.content.Context
import android.view.Surface
import com.vayunmathur.communicate.data.call.RtcMediaSession

/**
 * Pure-Rust video extension of [WhatsAppCallSession].
 *
 * Enables the bidirectional H.264 Constrained Baseline / VP8 video m-line on [RtcMediaSession] and
 * binds parcelled Android [Surface]s directly to `Camera2VideoSource` (local self-view) and
 * `VideoMediaDecoder` (remote peer video) — zero legacy libwebrtc, zero EGL/GL renderers.
 */
class WhatsAppVideoCallSession(
    context: Context,
    stunUrls: List<String> = RtcMediaSession.DEFAULT_STUN_URLS,
    loopbackOnly: Boolean = false,
) : WhatsAppCallSession(
    appContext = context,
    enableVideo = true,
    stunUrls = stunUrls,
    loopbackOnly = loopbackOnly,
) {
    /** Attach cross-process or local [Surface]s rendered via `Camera2VideoSource` + `VideoMediaDecoder`. */
    fun attachSurfaces(local: Surface?, remote: Surface?) {
        attachLocalSurface(local)
        attachRemoteSurface(remote)
    }

    fun attachLocalSurface(local: Surface?) {
        mediaSession.attachLocalSurface(local)
    }

    fun attachRemoteSurface(remote: Surface?) {
        mediaSession.attachRemoteSurface(remote)
    }

    fun switchCamera() {
        mediaSession.switchCamera()
    }

    fun setVideoEnabled(enabled: Boolean) {
        mediaSession.setVideoEnabled(enabled)
    }

    /** Send an RTCP PLI/FIR requesting a fresh keyframe from the remote video sender. */
    fun requestRemoteKeyframe(): Boolean = mediaSession.requestRemoteKeyframe()

    /** Latest TWCC/REMB egress bitrate estimate in bps, or `-1L` if unavailable. */
    fun egressBitrateBps(): Long = mediaSession.egressBitrateBps()
}
