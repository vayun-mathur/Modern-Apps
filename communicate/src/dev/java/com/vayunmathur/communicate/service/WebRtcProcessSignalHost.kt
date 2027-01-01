package com.vayunmathur.communicate.service

import android.content.Context
import android.os.IBinder
import android.os.Parcel
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.readBytesList
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.readOptionalIntent
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.readOptionalSurface
import com.vayunmathur.communicate.data.signal.SignalRemoteCallBridge
import com.vayunmathur.communicate.data.signal.call.SignalCallManager
import com.vayunmathur.communicate.data.signal.call.SignalGroupCallManager
import com.vayunmathur.communicate.data.signal.call.accept
import com.vayunmathur.communicate.data.signal.call.attachLocalSurface
import com.vayunmathur.communicate.data.signal.call.attachRemoteSurface
import com.vayunmathur.communicate.data.signal.call.ensureInitialized
import com.vayunmathur.communicate.data.signal.call.flipCamera
import com.vayunmathur.communicate.data.signal.call.hangup
import com.vayunmathur.communicate.data.signal.call.placeCall
import com.vayunmathur.communicate.data.signal.call.receivedAnswer
import com.vayunmathur.communicate.data.signal.call.receivedBusy
import com.vayunmathur.communicate.data.signal.call.receivedHangup
import com.vayunmathur.communicate.data.signal.call.receivedIceCandidates
import com.vayunmathur.communicate.data.signal.call.receivedOffer
import com.vayunmathur.communicate.data.signal.call.setAudioEnabled
import com.vayunmathur.communicate.data.signal.call.setScreenShareEnabled
import com.vayunmathur.communicate.data.signal.call.setVideoEnabled
import com.vayunmathur.communicate.data.signal.transport.SignalTrust
import com.vayunmathur.communicate.data.call.WebRtcProcessContract as C

/**
 * `:webrtc` worker host for Signal 1:1 (pure-Rust `communicate_rtc` via [SignalCallManager] +
 * zero-copy [android.view.Surface] rendering) and Signal Group SFU ([SignalGroupCallManager],
 * Phase D pending). Pure Kotlin host with zero RingRTC/libwebrtc imports.
 */
internal object WebRtcProcessSignalHost {
    private val lock = Any()

    @Volatile private var callManager: SignalCallManager? = null
    @Volatile private var groupManager: SignalGroupCallManager? = null
    @Volatile private var callbackBinder: IBinder? = null

    fun handleTransaction(context: Context, code: Int, data: Parcel, reply: Parcel): Boolean {
        when (code) {
            C.TX_SIGNAL_ENSURE_INIT -> {
                val localAci = data.readString().orEmpty()
                data.readStrongBinder()?.let { callbackBinder = it }
                writeBool(reply, ensureManager(context).ensureInitialized(localAci))
            }
            C.TX_SIGNAL_PLACE_CALL -> {
                val localAci = data.readString().orEmpty()
                val localDeviceId = data.readInt()
                val remoteAci = data.readString().orEmpty()
                val video = data.readInt() != 0
                data.readStrongBinder()?.let { callbackBinder = it }
                writeBool(reply, ensureManager(context).placeCall(localAci, localDeviceId, remoteAci, video))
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
                val surface = data.readOptionalSurface()
                val mgr = callManager
                if (mgr != null) mgr.attachLocalSurface(surface) else runCatching { surface?.release() }
                reply.writeInt(C.STATUS_OK)
            }
            C.TX_SIGNAL_ATTACH_REMOTE_SURFACE -> {
                val surface = data.readOptionalSurface()
                val mgr = callManager
                if (mgr != null) mgr.attachRemoteSurface(surface) else runCatching { surface?.release() }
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
            callManager?.attachLocalSurface(null)
            callManager?.attachRemoteSurface(null)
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
        val gm = groupManager ?: synchronized(lock) {
            groupManager ?: SignalGroupCallManager.create(
                appContext = context.applicationContext,
                localAci = localAci,
                sslSocketFactory = { SignalTrust.sslSocketFactory(context.applicationContext) },
                signaling = BinderSignalGroupSignaling { callbackBinder },
            )?.also { groupManager = it }
        }
        writeBool(reply, gm?.connect(groupIdentifier) ?: false)
    }

    private fun writeBool(reply: Parcel, value: Boolean) {
        reply.writeInt(C.STATUS_OK)
        reply.writeInt(if (value) 1 else 0)
    }
}
