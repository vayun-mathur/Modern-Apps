package com.vayunmathur.communicate.data.call

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.RemoteException
import android.view.Surface
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.writeBytesList
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.writeOptionalIntent
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.writeOptionalSurface
import com.vayunmathur.library.log.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import com.vayunmathur.communicate.data.call.WebRtcProcessContract as C

/**
 * Main-process Binder client for `WebRtcProcessService` (`android:process=":webrtc"`).
 *
 * Binds fail-closed on real Android ART (never falling back to in-process `libringrtc.so`) and
 * stays pure Android/Kotlin with zero `org.webrtc.*` or `org.signal.ringrtc.*` imports.
 */
@SuppressLint("StaticFieldLeak")
object WebRtcProcessClient {
    private const val TAG = "WebRtcProcessClient"
    private const val BIND_TIMEOUT_MS = 10_000L

    private val bindLock = Any()
    private val bindAttempts = AtomicInteger(0)
    @Volatile private var appContext: Context? = null
    @Volatile private var remoteBinder: IBinder? = null
    private var activeConnection: ServiceConnection? = null
    private var connectLatch: CountDownLatch? = null

    /** Test seam for exercising Binder Parcel round-trips in Robolectric unit tests. */
    @Volatile
    var binderOverrideForTest: IBinder? = null

    /** True on Android ART or when [binderOverrideForTest] is installed. */
    val useRemoteProcess: Boolean
        get() = WebRtcInit.isAndroidArtRuntime || binderOverrideForTest != null

    /** True while an active Binder connection to `:webrtc` is alive. */
    val isBound: Boolean
        get() = remoteBinder?.isBinderAlive == true

    /** Number of `bindService` attempts initiated for `:webrtc` in this process lifetime. */
    fun bindAttemptCount(): Int = bindAttempts.get()

    /** Stores application context only; binding to `:webrtc` is strictly lazy on first call transaction. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Executes one Binder transaction against `:webrtc`, auto-rebinding once on process death. */
    fun <T> transact(code: Int, writeArgs: (Parcel) -> Unit = {}, readReply: (Parcel) -> T): T {
        val override = binderOverrideForTest
        if (override != null && !WebRtcInit.isAndroidArtRuntime) {
            return transactOnce(override, code, writeArgs, readReply)
        }
        val first = ensureBound()
        return try {
            transactOnce(first, code, writeArgs, readReply)
        } catch (dead: DeadObjectException) {
            Log.status(TAG, ":webrtc worker died; rebinding once", dead)
            resetConnection()
            transactOnce(ensureBound(), code, writeArgs, readReply)
        } catch (remote: RemoteException) {
            Log.status(TAG, ":webrtc IPC failed; rebinding once", remote)
            resetConnection()
            transactOnce(ensureBound(), code, writeArgs, readReply)
        }
    }

    private fun Parcel.writeBool(value: Boolean) = writeInt(if (value) 1 else 0)
    private fun txUnit(code: Int, write: (Parcel) -> Unit = {}) = transact(code, write) {}
    private fun txBool(code: Int, write: (Parcel) -> Unit = {}): Boolean = transact(code, write) { it.readInt() != 0 }
    private fun txStr(code: Int, write: (Parcel) -> Unit = {}): String =
        transact(code, write) { it.readString().orEmpty() }

    // ---- Google Voice ----
    fun gvInit() = txUnit(C.TX_GV_INIT)
    fun gvCreateOffer(): String = txStr(C.TX_GV_CREATE_OFFER)
    fun gvSetRemoteAnswer(sdp: String) = txUnit(C.TX_GV_SET_REMOTE_ANSWER) { it.writeString(sdp) }
    fun gvCreateAnswer(offerSdp: String): String = txStr(C.TX_GV_CREATE_ANSWER) { it.writeString(offerSdp) }
    fun gvSetMuted(muted: Boolean) = txUnit(C.TX_GV_SET_MUTED) { it.writeBool(muted) }
    fun gvSetSpeaker(on: Boolean) = txUnit(C.TX_GV_SET_SPEAKER) { it.writeBool(on) }
    fun gvSendDtmf(digits: String) = txUnit(C.TX_GV_SEND_DTMF) { it.writeString(digits) }
    fun gvClose() = txUnit(C.TX_GV_CLOSE)

    // ---- WhatsApp ----
    fun waInit(video: Boolean) = txUnit(C.TX_WA_INIT) { it.writeBool(video) }
    fun waCreateOffer(): String = txStr(C.TX_WA_CREATE_OFFER)
    fun waSetRemoteAnswer(sdp: String) = txUnit(C.TX_WA_SET_REMOTE_ANSWER) { it.writeString(sdp) }
    fun waCreateAnswer(offerSdp: String): String = txStr(C.TX_WA_CREATE_ANSWER) { it.writeString(offerSdp) }
    fun waAddRemoteCandidate(candidate: String, sdpMid: String = "0", sdpMLineIndex: Int = 0) =
        txUnit(C.TX_WA_ADD_REMOTE_CANDIDATE) {
            it.writeString(candidate)
            it.writeString(sdpMid)
            it.writeInt(sdpMLineIndex)
        }
    fun waSetMuted(muted: Boolean) = txUnit(C.TX_WA_SET_MUTED) { it.writeBool(muted) }
    fun waSetSpeaker(on: Boolean) = txUnit(C.TX_WA_SET_SPEAKER) { it.writeBool(on) }
    fun waSwitchCamera() = txUnit(C.TX_WA_SWITCH_CAMERA)
    fun waSetVideoEnabled(enabled: Boolean) = txUnit(C.TX_WA_SET_VIDEO_ENABLED) { it.writeBool(enabled) }
    fun waAttachSurfaces(local: Surface?, remote: Surface?, mask: Int = C.WA_SURFACE_MASK_BOTH) =
        txUnit(C.TX_WA_ATTACH_SURFACES) {
            it.writeInt(mask)
            it.writeOptionalSurface(local)
            it.writeOptionalSurface(remote)
        }
    fun waAttachLocalSurface(local: Surface?) = waAttachSurfaces(local, null, C.WA_SURFACE_MASK_LOCAL)
    fun waAttachRemoteSurface(remote: Surface?) = waAttachSurfaces(null, remote, C.WA_SURFACE_MASK_REMOTE)
    fun waClose() = txUnit(C.TX_WA_CLOSE)

    // ---- Signal 1:1 & Group RingRTC ----
    fun signalEnsureInit(localAci: String, callback: IBinder): Boolean = txBool(C.TX_SIGNAL_ENSURE_INIT) {
        it.writeString(localAci)
        it.writeStrongBinder(callback)
    }

    fun signalPlaceCall(
        localAci: String,
        localDeviceId: Int,
        remoteAci: String,
        video: Boolean,
        callback: IBinder,
    ): Boolean = txBool(C.TX_SIGNAL_PLACE_CALL) {
        it.writeString(localAci)
        it.writeInt(localDeviceId)
        it.writeString(remoteAci)
        it.writeBool(video)
        it.writeStrongBinder(callback)
    }

    fun signalAccept(callId: Long): Boolean = txBool(C.TX_SIGNAL_ACCEPT) { it.writeLong(callId) }
    fun signalHangup(): Boolean = txBool(C.TX_SIGNAL_HANGUP)
    fun signalSetAudioEnabled(enabled: Boolean): Boolean =
        txBool(C.TX_SIGNAL_SET_AUDIO_ENABLED) { it.writeBool(enabled) }
    fun signalSetVideoEnabled(enabled: Boolean): Boolean =
        txBool(C.TX_SIGNAL_SET_VIDEO_ENABLED) { it.writeBool(enabled) }
    fun signalSetScreenShare(enabled: Boolean, permission: Intent?): Boolean = txBool(C.TX_SIGNAL_SET_SCREEN_SHARE) {
        it.writeBool(enabled)
        it.writeOptionalIntent(permission)
    }
    fun signalFlipCamera() = txUnit(C.TX_SIGNAL_FLIP_CAMERA)

    fun signalReceivedOffer(
        callId: Long,
        senderAci: String,
        senderDeviceId: Int,
        localDeviceId: Int,
        opaque: ByteArray,
        messageAgeSec: Long,
        video: Boolean,
    ) = txUnit(C.TX_SIGNAL_RECEIVED_OFFER) {
        it.writeLong(callId)
        it.writeString(senderAci)
        it.writeInt(senderDeviceId)
        it.writeInt(localDeviceId)
        it.writeByteArray(opaque)
        it.writeLong(messageAgeSec)
        it.writeBool(video)
    }

    fun signalReceivedAnswer(callId: Long, senderAci: String, senderDeviceId: Int, opaque: ByteArray) =
        txUnit(C.TX_SIGNAL_RECEIVED_ANSWER) {
            it.writeLong(callId)
            it.writeString(senderAci)
            it.writeInt(senderDeviceId)
            it.writeByteArray(opaque)
        }

    fun signalReceivedIce(callId: Long, senderAci: String, senderDeviceId: Int, candidates: List<ByteArray>) =
        txUnit(C.TX_SIGNAL_RECEIVED_ICE) {
            it.writeLong(callId)
            it.writeString(senderAci)
            it.writeInt(senderDeviceId)
            it.writeBytesList(candidates)
        }

    fun signalReceivedHangup(callId: Long, senderAci: String, senderDeviceId: Int, typeCode: Int, deviceId: Int) =
        txUnit(C.TX_SIGNAL_RECEIVED_HANGUP) {
            it.writeLong(callId)
            it.writeString(senderAci)
            it.writeInt(senderDeviceId)
            it.writeInt(typeCode)
            it.writeInt(deviceId)
        }

    fun signalReceivedBusy(callId: Long, senderAci: String, senderDeviceId: Int) =
        txUnit(C.TX_SIGNAL_RECEIVED_BUSY) {
            it.writeLong(callId)
            it.writeString(senderAci)
            it.writeInt(senderDeviceId)
        }

    fun signalAttachLocalSurface(surface: Surface?) =
        txUnit(C.TX_SIGNAL_ATTACH_LOCAL_SURFACE) { it.writeOptionalSurface(surface) }
    fun signalAttachRemoteSurface(surface: Surface?) =
        txUnit(C.TX_SIGNAL_ATTACH_REMOTE_SURFACE) { it.writeOptionalSurface(surface) }

    fun signalGroupConnect(localAci: String, groupIdentifier: ByteArray, callback: IBinder): Boolean =
        txBool(C.TX_SIGNAL_GROUP_CONNECT) {
            it.writeString(localAci)
            it.writeByteArray(groupIdentifier)
            it.writeStrongBinder(callback)
        }
    fun signalGroupJoin() = txUnit(C.TX_SIGNAL_GROUP_JOIN)
    fun signalGroupLeave() = txUnit(C.TX_SIGNAL_GROUP_LEAVE)
    fun signalGroupSetAudioMuted(muted: Boolean) = txUnit(C.TX_SIGNAL_GROUP_SET_AUDIO_MUTED) { it.writeBool(muted) }
    fun signalGroupSetVideoMuted(muted: Boolean, isScreenShare: Boolean = false) =
        txUnit(C.TX_SIGNAL_GROUP_SET_VIDEO_MUTED) {
            it.writeBool(muted)
            it.writeBool(isScreenShare)
        }

    // ---- Binder transport ----
    private fun <T> transactOnce(binder: IBinder, code: Int, writeArgs: (Parcel) -> Unit, readReply: (Parcel) -> T): T {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(C.DESCRIPTOR)
            writeArgs(data)
            if (!binder.transact(code, data, reply, 0)) throw RemoteException(":webrtc transact $code returned false")
            return when (val status = reply.readInt()) {
                C.STATUS_OK -> readReply(reply)
                C.STATUS_ILLEGAL_STATE -> throw IllegalStateException(reply.readString().orEmpty())
                else -> throw IllegalStateException(reply.readString().orEmpty().ifEmpty { ":webrtc error $status" })
            }
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun ensureBound(): IBinder {
        remoteBinder?.takeIf { it.isBinderAlive }?.let { return it }
        val ctx = checkNotNull(appContext) { "WebRtcProcessClient.init(context) must be called before WebRTC ops" }
        val latch = synchronized(bindLock) {
            remoteBinder?.takeIf { it.isBinderAlive }?.let { return it }
            connectLatch ?: startBindingLocked(ctx)
        }
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "WebRtcProcessService not yet bound (fail-closed; refusing to block main thread)"
        }
        val ok = latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        val result = remoteBinder?.takeIf { it.isBinderAlive }
        if (!ok || result == null) {
            resetConnection()
            error("Timed out binding WebRtcProcessService (fail-closed; no in-process fallback)")
        }
        return result
    }

    private fun startBindingLocked(ctx: Context): CountDownLatch {
        val latch = CountDownLatch(1)
        connectLatch = latch
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                synchronized(bindLock) {
                    remoteBinder = service
                    connectLatch?.countDown()
                    connectLatch = null
                }
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                synchronized(bindLock) { remoteBinder = null }
            }
            override fun onBindingDied(name: ComponentName?) = resetConnection()
        }
        val intent = Intent().setComponent(ComponentName(ctx.packageName, C.SERVICE_CLASS_NAME))
        bindAttempts.incrementAndGet()
        if (!ctx.bindService(intent, conn, Context.BIND_AUTO_CREATE)) {
            connectLatch = null
            error("Failed to bind WebRtcProcessService (fail-closed; no in-process fallback)")
        }
        activeConnection = conn
        return latch
    }

    private fun resetConnection() {
        val ctx = appContext
        val conn = synchronized(bindLock) {
            remoteBinder = null
            connectLatch?.countDown()
            connectLatch = null
            activeConnection.also { activeConnection = null }
        }
        if (ctx != null && conn != null) runCatching { ctx.unbindService(conn) }
    }
}
