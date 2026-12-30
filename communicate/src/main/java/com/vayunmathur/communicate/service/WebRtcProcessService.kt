package com.vayunmathur.communicate.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.DESCRIPTOR
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.STATUS_ERROR
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.STATUS_ILLEGAL_STATE
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.STATUS_OK
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_GV_CLOSE
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_GV_CREATE_ANSWER
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_GV_CREATE_OFFER
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_GV_INIT
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_GV_SEND_DTMF
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_GV_SET_MUTED
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_GV_SET_REMOTE_ANSWER
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_GV_SET_SPEAKER
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.isWebRtcTransaction
import com.vayunmathur.communicate.data.googlevoice.call.WebRtcAudioSession
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.seccomp.SeccompSandbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Dedicated WebRTC / RingRTC worker process (`android:process=":webrtc"`).
 *
 * Hosts `libringrtc.so` and all `org.webrtc.*` / `org.signal.ringrtc.*` execution out of the main
 * app process: Google Voice audio directly in `src/main`, and WhatsApp + Signal calling via the
 * variant-scoped [WebRtcProcessDevDelegate].
 */
class WebRtcProcessService : Service() {

    private val binder by lazy { WebRtcProcessBinder(applicationContext) }

    override fun onCreate() {
        super.onCreate()
        // SeccompInitProvider does not run in secondary processes (no android:multiprocess).
        val seccompStatus = SeccompSandbox.installForApp(applicationContext)
        NetworkClient.init(applicationContext, TrustBundle.STANDARD)
        Log.status(TAG, ":webrtc worker ready: seccomp=$seccompStatus")
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        binder.closeAll()
        WebRtcProcessDevDelegate.closeAll()
        super.onDestroy()
    }

    /** Test factory for Robolectric Binder round-trip verification. */
    companion object {
        private const val TAG = "WebRtcProcessService"

        internal fun createBinderForTest(context: Context): IBinder =
            WebRtcProcessBinder(context.applicationContext)
    }
}

private class WebRtcProcessBinder(private val appContext: Context) : Binder() {
    private val gvLock = Any()

    @Volatile
    private var gvSession: WebRtcAudioSession? = null

    fun closeAll() {
        synchronized(gvLock) {
            runCatching { gvSession?.close() }
            gvSession = null
        }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (!isWebRtcTransaction(code)) {
            return super.onTransact(code, data, reply, flags)
        }
        val out = reply ?: return true
        data.enforceInterface(DESCRIPTOR)
        try {
            if (!handleGoogleVoice(code, data, out) &&
                !WebRtcProcessDevDelegate.handleTransaction(appContext, code, data, out)
            ) {
                out.writeInt(STATUS_ILLEGAL_STATE)
                out.writeString("Unsupported :webrtc transaction $code")
            }
        } catch (expected: IllegalStateException) {
            out.writeInt(STATUS_ILLEGAL_STATE)
            out.writeString(expected.message.orEmpty())
        } catch (expected: Throwable) {
            out.writeInt(STATUS_ERROR)
            out.writeString(expected.message ?: expected::class.java.simpleName)
        }
        return true
    }

    private fun handleGoogleVoice(code: Int, data: Parcel, out: Parcel): Boolean {
        when (code) {
            TX_GV_INIT -> {
                synchronized(gvLock) {
                    runCatching { gvSession?.close() }
                    gvSession = WebRtcAudioSession(appContext).also { it.initialize() }
                }
                out.writeInt(STATUS_OK)
            }
            TX_GV_CREATE_OFFER -> {
                val session = requireGvSession()
                val sdp = runBlocking(Dispatchers.IO) { session.createOffer() }
                out.writeInt(STATUS_OK)
                out.writeString(sdp)
            }
            TX_GV_SET_REMOTE_ANSWER -> {
                val sdp = data.readString().orEmpty()
                val session = requireGvSession()
                runBlocking(Dispatchers.IO) { session.setRemoteAnswer(sdp) }
                out.writeInt(STATUS_OK)
            }
            TX_GV_CREATE_ANSWER -> {
                val offerSdp = data.readString().orEmpty()
                val session = requireGvSession()
                val answer = runBlocking(Dispatchers.IO) { session.createAnswer(offerSdp) }
                out.writeInt(STATUS_OK)
                out.writeString(answer)
            }
            TX_GV_SET_MUTED -> {
                gvSession?.setMuted(data.readInt() != 0)
                out.writeInt(STATUS_OK)
            }
            TX_GV_SET_SPEAKER -> {
                gvSession?.setSpeaker(data.readInt() != 0)
                out.writeInt(STATUS_OK)
            }
            TX_GV_SEND_DTMF -> {
                gvSession?.sendDtmf(data.readString().orEmpty())
                out.writeInt(STATUS_OK)
            }
            TX_GV_CLOSE -> {
                closeAll()
                out.writeInt(STATUS_OK)
            }
            else -> return false
        }
        return true
    }

    private fun requireGvSession(): WebRtcAudioSession =
        gvSession ?: throw IllegalStateException("Google Voice WebRTC session not initialized")
}
