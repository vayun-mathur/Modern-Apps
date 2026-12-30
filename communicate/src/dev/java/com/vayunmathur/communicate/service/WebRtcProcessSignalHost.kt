package com.vayunmathur.communicate.service

import android.content.Context
import android.os.IBinder
import android.os.Parcel
import android.view.Surface
import com.vayunmathur.communicate.data.call.SurfaceVideoSink
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.readBytesList
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.readOptionalIntent
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.readOptionalSurface
import com.vayunmathur.communicate.data.signal.SignalRemoteCallBridge
import com.vayunmathur.communicate.data.signal.call.SignalCallManager
import com.vayunmathur.communicate.data.signal.call.SignalGroupCallManager
import com.vayunmathur.communicate.data.signal.call.accept
import com.vayunmathur.communicate.data.signal.call.eglBaseForGroupCalls
import com.vayunmathur.communicate.data.signal.call.eglContext
import com.vayunmathur.communicate.data.signal.call.ensureInitialized
import com.vayunmathur.communicate.data.signal.call.flipCamera
import com.vayunmathur.communicate.data.signal.call.hangup
import com.vayunmathur.communicate.data.signal.call.placeCall
import com.vayunmathur.communicate.data.signal.call.receivedAnswer
import com.vayunmathur.communicate.data.signal.call.receivedBusy
import com.vayunmathur.communicate.data.signal.call.receivedHangup
import com.vayunmathur.communicate.data.signal.call.receivedIceCandidates
import com.vayunmathur.communicate.data.signal.call.receivedOffer
import com.vayunmathur.communicate.data.signal.call.ringRtcCallManager
import com.vayunmathur.communicate.data.signal.call.setAudioEnabled
import com.vayunmathur.communicate.data.signal.call.setScreenShareEnabled
import com.vayunmathur.communicate.data.signal.call.setVideoEnabled
import com.vayunmathur.communicate.data.signal.transport.SignalTrust
import com.vayunmathur.library.log.Log
import com.vayunmathur.communicate.data.call.WebRtcProcessContract as C

/**
 * `:webrtc` worker host for Signal 1:1 ([SignalCallManager]) and group ([SignalGroupCallManager])
 * RingRTC calling. Executes RingRTC HTTP requests directly in `:webrtc` via [SignalTrust] and
 * renders video onto cross-process [Surface]s via [SurfaceVideoSink].
 */
internal object WebRtcProcessSignalHost {
    private const val TAG = "WebRtcProcessSignalHost"
    private val lock = Any()

    @Volatile private var callManager: SignalCallManager? = null
    @Volatile private var groupManager: SignalGroupCallManager? = null
    @Volatile private var callbackBinder: IBinder? = null
    @Volatile private var localSink: SurfaceVideoSink? = null
    @Volatile private var remoteSink: SurfaceVideoSink? = null

    fun handleTransaction(context: Context, code: Int, data: Parcel, reply: Parcel): Boolean {
        when (code) {
            C.TX_SIGNAL_ENSURE_INIT -> {
                val localAci = data.readString().orEmpty()
                data.readStrongBinder()?.let { callbackBinder = it }
                val ok = ensureManager(context).ensureInitialized(localAci) != null
                reply.writeInt(C.STATUS_OK)
                reply.writeInt(if (ok) 1 else 0)
            }
            C.TX_SIGNAL_PLACE_CALL -> {
                val localAci = data.readString().orEmpty()
                val localDeviceId = data.readInt()
                val remoteAci = data.readString().orEmpty()
                val video = data.readInt() != 0
                data.readStrongBinder()?.let { callbackBinder = it }
                val ok = ensureManager(context).placeCall(localAci, localDeviceId, remoteAci, video)
                reply.writeInt(C.STATUS_OK)
                reply.writeInt(if (ok) 1 else 0)
            }
            C.TX_SIGNAL_ACCEPT -> writeBool(reply, callManager?.accept(data.readLong()) ?: false)
            C.TX_SIGNAL_HANGUP -> writeBool(reply, callManager?.hangup() ?: false)
            C.TX_SIGNAL_SET_AUDIO_ENABLED ->
                writeBool(reply, callManager?.setAudioEnabled(data.readInt() != 0) ?: false)
            C.TX_SIGNAL_SET_VIDEO_ENABLED ->
                writeBool(reply, callManager?.setVideoEnabled(data.readInt() != 0) ?: false)
            C.TX_SIGNAL_SET_SCREEN_SHARE -> {
                val enabled = data.readInt() != 0
                val permission = data.readOptionalIntent()
                writeBool(reply, callManager?.setScreenShareEnabled(enabled, permission) ?: false)
            }
            C.TX_SIGNAL_FLIP_CAMERA -> {
                callManager?.flipCamera()
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_RECEIVED_OFFER -> {
                callManager?.receivedOffer(
                    callId = data.readLong(),
                    senderAci = data.readString().orEmpty(),
                    senderDeviceId = data.readInt(),
                    localDeviceId = data.readInt(),
                    opaque = data.createByteArray() ?: ByteArray(0),
                    messageAgeSec = data.readLong(),
                    video = data.readInt() != 0,
                )
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_RECEIVED_ANSWER -> {
                callManager?.receivedAnswer(
                    callId = data.readLong(),
                    senderAci = data.readString().orEmpty(),
                    senderDeviceId = data.readInt(),
                    opaque = data.createByteArray() ?: ByteArray(0),
                )
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_RECEIVED_ICE -> {
                callManager?.receivedIceCandidates(
                    callId = data.readLong(),
                    senderAci = data.readString().orEmpty(),
                    senderDeviceId = data.readInt(),
                    candidates = data.readBytesList(),
                )
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_RECEIVED_HANGUP -> {
                callManager?.receivedHangup(
                    callId = data.readLong(),
                    senderAci = data.readString().orEmpty(),
                    senderDeviceId = data.readInt(),
                    type = SignalRemoteCallBridge.hangupTypeFromCode(data.readInt()),
                    deviceId = data.readInt(),
                )
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_RECEIVED_BUSY -> {
                callManager?.receivedBusy(data.readLong(), data.readString().orEmpty(), data.readInt())
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_ATTACH_LOCAL_SURFACE -> {
                attachSurface(data.readOptionalSurface(), isLocal = true)
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_ATTACH_REMOTE_SURFACE -> {
                attachSurface(data.readOptionalSurface(), isLocal = false)
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_GROUP_CONNECT -> handleGroupConnect(context, data, reply)
            C.TX_SIGNAL_GROUP_JOIN -> {
                groupManager?.join()
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_GROUP_LEAVE -> {
                groupManager?.leave()
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_GROUP_SET_AUDIO_MUTED -> {
                groupManager?.setAudioMuted(data.readInt() != 0)
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_GROUP_SET_VIDEO_MUTED -> {
                groupManager?.setVideoMuted(data.readInt() != 0, data.readInt() != 0)
                reply.writeInt(C.STATUS_OK)
            }
            else -> return false
        }
        return true
    }

    fun closeAll() {
        synchronized(lock) {
            runCatching { groupManager?.leave() }
            runCatching { callManager?.hangup() }
            detachSurfaceLocked(isLocal = true)
            detachSurfaceLocked(isLocal = false)
            groupManager = null
            callManager = null
            callbackBinder = null
        }
    }

    private fun ensureManager(context: Context): SignalCallManager =
        callManager ?: synchronized(lock) {
            callManager ?: SignalCallManager(
                appContext = context.applicationContext,
                signaling = BinderSignalCallSignaling { callbackBinder },
                sslSocketFactory = { SignalTrust.sslSocketFactory(context.applicationContext) },
            ).also { callManager = it }
        }

    private fun handleGroupConnect(context: Context, data: Parcel, reply: Parcel) {
        val localAci = data.readString().orEmpty()
        val groupIdentifier = data.createByteArray() ?: ByteArray(0)
        data.readStrongBinder()?.let { callbackBinder = it }
        val manager = ensureManager(context)
        val ok = if (manager.ensureInitialized(localAci) == null) {
            false
        } else {
            val gm = groupManager ?: synchronized(lock) {
                groupManager ?: run {
                    val ringRtc = manager.ringRtcCallManager() ?: return@run null
                    val egl = manager.eglBaseForGroupCalls() ?: return@run null
                    SignalGroupCallManager(
                        appContext = context.applicationContext,
                        callManager = ringRtc,
                        eglBase = egl,
                        signaling = BinderSignalGroupSignaling { callbackBinder },
                    ).also { groupManager = it }
                }
            }
            gm?.connect(groupIdentifier) ?: false
        }
        writeBool(reply, ok)
    }

    private fun attachSurface(surface: Surface?, isLocal: Boolean) {
        synchronized(lock) {
            detachSurfaceLocked(isLocal)
            if (surface == null) return
            val manager = callManager
            val eglCtx = manager?.eglContext()
            if (manager == null || eglCtx == null) {
                runCatching { surface.release() }
                return
            }
            val sink = runCatching {
                SurfaceVideoSink(
                    name = if (isLocal) "signal_local" else "signal_remote",
                    eglContext = eglCtx,
                    surface = surface,
                    mirror = isLocal,
                )
            }.onFailure {
                Log.status(TAG, "failed to create SurfaceVideoSink (local=$isLocal)", it)
                runCatching { surface.release() }
            }.getOrNull() ?: return
            if (isLocal) {
                localSink = sink
                manager.localVideoSink.attach(sink)
            } else {
                remoteSink = sink
                manager.remoteVideoSink.attach(sink)
            }
        }
    }

    private fun detachSurfaceLocked(isLocal: Boolean) {
        if (isLocal) {
            callManager?.localVideoSink?.attach(null)
            runCatching { localSink?.release() }
            localSink = null
        } else {
            callManager?.remoteVideoSink?.attach(null)
            runCatching { remoteSink?.release() }
            remoteSink = null
        }
    }

    private fun writeBool(reply: Parcel, value: Boolean) {
        reply.writeInt(C.STATUS_OK)
        reply.writeInt(if (value) 1 else 0)
    }
}
