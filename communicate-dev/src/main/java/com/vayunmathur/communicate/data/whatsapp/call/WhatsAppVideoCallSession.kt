package com.vayunmathur.communicate.data.whatsapp.call

import android.content.Context
import android.view.Surface
import com.vayunmathur.communicate.data.call.SurfaceVideoSink
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnectionFactory
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * Video extension of [WhatsAppCallSession] (Phase E / Feature 4). Adds a camera
 * `VideoSource`/`VideoTrack` (WebRTC `Camera2Enumerator`), local/remote `SurfaceViewRenderer`
 * rendering off the shared `EglBase`, camera switch, and `OfferToReceiveVideo=true`.
 *
 * Renderers are owned by the UI ([WhatsAppCallScreen]); it calls [attachRenderers] once the
 * surfaces are laid out. Everything else (SDP/ICE, mute, speaker) is inherited from the base.
 */
class WhatsAppVideoCallSession(context: Context) : WhatsAppCallSession(context) {

    private var videoCapturer: CameraVideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var localSurfaceSink: SurfaceVideoSink? = null
    private var remoteSurfaceSink: SurfaceVideoSink? = null
    private var remoteVideoTrack: VideoTrack? = null

    private companion object {
        private const val CAPTURE_WIDTH = 1280
        private const val CAPTURE_HEIGHT = 720
        private const val CAPTURE_FPS = 30
    }

    override fun offerConstraints(): MediaConstraints = MediaConstraints().apply {
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
    }

    override fun onPeerConnectionCreated(f: PeerConnectionFactory) {
        val capturer = createCameraCapturer() ?: return
        videoCapturer = capturer
        val helper = SurfaceTextureHelper.create("wa_capture", eglBase.eglBaseContext)
        surfaceHelper = helper
        val source = f.createVideoSource(false)
        videoSource = source
        capturer.initialize(helper, appContext, source.capturerObserver)

    runCatching { capturer.startCapture(CAPTURE_WIDTH, CAPTURE_HEIGHT, CAPTURE_FPS) }
        val track = f.createVideoTrack("wa_video", source)
        localVideoTrack = track
        peerConnection?.addTrack(track, listOf("wa_stream"))
    }

    /** Attach the UI renderers; also renders the local track immediately. */
    fun attachRenderers(local: SurfaceViewRenderer?, remote: SurfaceViewRenderer?) {
        localRenderer = local
        remoteRenderer = remote
        runCatching {
            local?.init(eglBase.eglBaseContext, null)
            remote?.init(eglBase.eglBaseContext, null)
        }
        local?.let { localVideoTrack?.addSink(it) }
        remoteVideoTrack?.let { t -> remote?.let { t.addSink(it) } }
    }

    /** Attach cross-process [Surface]s rendered inside `:webrtc` via [SurfaceVideoSink]. */
    fun attachSurfaces(local: Surface?, remote: Surface?) {
        attachLocalSurface(local)
        attachRemoteSurface(remote)
    }

    fun attachLocalSurface(local: Surface?) {
        localSurfaceSink?.let { old ->
            runCatching { localVideoTrack?.removeSink(old) }
            old.release()
        }
        localSurfaceSink = local?.let { surf ->
            runCatching {
                SurfaceVideoSink("wa_local", eglBase.eglBaseContext, surf, mirror = true).also { sink ->
                    localVideoTrack?.addSink(sink)
                }
            }.onFailure { runCatching { surf.release() } }.getOrNull()
        }
    }

    fun attachRemoteSurface(remote: Surface?) {
        remoteSurfaceSink?.let { old ->
            runCatching { remoteVideoTrack?.removeSink(old) }
            old.release()
        }
        remoteSurfaceSink = remote?.let { surf ->
            runCatching {
                SurfaceVideoSink("wa_remote", eglBase.eglBaseContext, surf, mirror = false).also { sink ->
                    remoteVideoTrack?.addSink(sink)
                }
            }.onFailure { runCatching { surf.release() } }.getOrNull()
        }
    }

    fun switchCamera() {
        runCatching { videoCapturer?.switchCamera(null) }
    }

    fun setVideoEnabled(enabled: Boolean) {
        localVideoTrack?.setEnabled(enabled)
    }

    private fun createCameraCapturer(): CameraVideoCapturer? {
        val enumerator = Camera2Enumerator(appContext)
        val names = enumerator.deviceNames
        // Prefer the front camera for calls.
        names.firstOrNull { enumerator.isFrontFacing(it) }?.let {
            return enumerator.createCapturer(it, null)
        }
        names.firstOrNull()?.let { return enumerator.createCapturer(it, null) }
        return null
    }

    override fun onRemoteTrack(receiver: org.webrtc.RtpReceiver?) {
        val track = receiver?.track() as? VideoTrack ?: return
        remoteVideoTrack = track
        remoteRenderer?.let { track.addSink(it) }
        remoteSurfaceSink?.let { track.addSink(it) }
    }

    override fun close() {
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { surfaceHelper?.dispose() }
        runCatching { localRenderer?.release() }
        runCatching { remoteRenderer?.release() }
        runCatching { localSurfaceSink?.release() }
        runCatching { remoteSurfaceSink?.release() }
        videoCapturer = null
        videoSource = null
        localVideoTrack = null
        remoteVideoTrack = null
        surfaceHelper = null
        localRenderer = null
        remoteRenderer = null
        localSurfaceSink = null
        remoteSurfaceSink = null
        super.close()
    }
}
