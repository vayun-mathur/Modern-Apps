package com.vayunmathur.communicate.data.call

import android.content.Intent
import android.os.IBinder
import android.os.Parcel
import android.view.Surface

/**
 * Pure Android/Kotlin Binder IPC contract between the main app process and `WebRtcProcessService`
 * (`android:process=":webrtc"`). Carries zero `org.webrtc.*` or `org.signal.ringrtc.*` types.
 */
object WebRtcProcessContract {
    const val DESCRIPTOR = "com.vayunmathur.communicate.service.IWebRtcProcess"
    const val SIGNAL_CALLBACK_DESCRIPTOR = "com.vayunmathur.communicate.service.ISignalWebRtcCallback"
    const val SERVICE_CLASS_NAME = "com.vayunmathur.communicate.service.WebRtcProcessService"

    const val STATUS_OK = 0
    const val STATUS_ILLEGAL_STATE = 1
    const val STATUS_ERROR = 2

    // Google Voice WebRTC audio session (dev + release)
    const val TX_GV_INIT = IBinder.FIRST_CALL_TRANSACTION + 0
    const val TX_GV_CREATE_OFFER = IBinder.FIRST_CALL_TRANSACTION + 1
    const val TX_GV_SET_REMOTE_ANSWER = IBinder.FIRST_CALL_TRANSACTION + 2
    const val TX_GV_CREATE_ANSWER = IBinder.FIRST_CALL_TRANSACTION + 3
    const val TX_GV_SET_MUTED = IBinder.FIRST_CALL_TRANSACTION + 4
    const val TX_GV_SET_SPEAKER = IBinder.FIRST_CALL_TRANSACTION + 5
    const val TX_GV_SEND_DTMF = IBinder.FIRST_CALL_TRANSACTION + 6
    const val TX_GV_CLOSE = IBinder.FIRST_CALL_TRANSACTION + 7

    // WhatsApp WebRTC audio/video session (dev only)
    const val TX_WA_INIT = IBinder.FIRST_CALL_TRANSACTION + 20
    const val TX_WA_CREATE_OFFER = IBinder.FIRST_CALL_TRANSACTION + 21
    const val TX_WA_SET_REMOTE_ANSWER = IBinder.FIRST_CALL_TRANSACTION + 22
    const val TX_WA_CREATE_ANSWER = IBinder.FIRST_CALL_TRANSACTION + 23
    const val TX_WA_ADD_REMOTE_CANDIDATE = IBinder.FIRST_CALL_TRANSACTION + 24
    const val TX_WA_SET_MUTED = IBinder.FIRST_CALL_TRANSACTION + 25
    const val TX_WA_SET_SPEAKER = IBinder.FIRST_CALL_TRANSACTION + 26
    const val TX_WA_SWITCH_CAMERA = IBinder.FIRST_CALL_TRANSACTION + 27
    const val TX_WA_SET_VIDEO_ENABLED = IBinder.FIRST_CALL_TRANSACTION + 28
    const val TX_WA_ATTACH_SURFACES = IBinder.FIRST_CALL_TRANSACTION + 29
    const val TX_WA_CLOSE = IBinder.FIRST_CALL_TRANSACTION + 30

    const val WA_SURFACE_MASK_LOCAL = 1
    const val WA_SURFACE_MASK_REMOTE = 2
    const val WA_SURFACE_MASK_BOTH = WA_SURFACE_MASK_LOCAL or WA_SURFACE_MASK_REMOTE

    // Signal 1:1 & Group RingRTC (dev only)
    const val TX_SIGNAL_ENSURE_INIT = IBinder.FIRST_CALL_TRANSACTION + 40
    const val TX_SIGNAL_PLACE_CALL = IBinder.FIRST_CALL_TRANSACTION + 41
    const val TX_SIGNAL_ACCEPT = IBinder.FIRST_CALL_TRANSACTION + 42
    const val TX_SIGNAL_HANGUP = IBinder.FIRST_CALL_TRANSACTION + 43
    const val TX_SIGNAL_SET_AUDIO_ENABLED = IBinder.FIRST_CALL_TRANSACTION + 44
    const val TX_SIGNAL_SET_VIDEO_ENABLED = IBinder.FIRST_CALL_TRANSACTION + 45
    const val TX_SIGNAL_SET_SCREEN_SHARE = IBinder.FIRST_CALL_TRANSACTION + 46
    const val TX_SIGNAL_FLIP_CAMERA = IBinder.FIRST_CALL_TRANSACTION + 47
    const val TX_SIGNAL_RECEIVED_OFFER = IBinder.FIRST_CALL_TRANSACTION + 48
    const val TX_SIGNAL_RECEIVED_ANSWER = IBinder.FIRST_CALL_TRANSACTION + 49
    const val TX_SIGNAL_RECEIVED_ICE = IBinder.FIRST_CALL_TRANSACTION + 50
    const val TX_SIGNAL_RECEIVED_HANGUP = IBinder.FIRST_CALL_TRANSACTION + 51
    const val TX_SIGNAL_RECEIVED_BUSY = IBinder.FIRST_CALL_TRANSACTION + 52
    const val TX_SIGNAL_ATTACH_LOCAL_SURFACE = IBinder.FIRST_CALL_TRANSACTION + 53
    const val TX_SIGNAL_ATTACH_REMOTE_SURFACE = IBinder.FIRST_CALL_TRANSACTION + 54
    const val TX_SIGNAL_GROUP_CONNECT = IBinder.FIRST_CALL_TRANSACTION + 55
    const val TX_SIGNAL_GROUP_JOIN = IBinder.FIRST_CALL_TRANSACTION + 56
    const val TX_SIGNAL_GROUP_LEAVE = IBinder.FIRST_CALL_TRANSACTION + 57
    const val TX_SIGNAL_GROUP_SET_AUDIO_MUTED = IBinder.FIRST_CALL_TRANSACTION + 58
    const val TX_SIGNAL_GROUP_SET_VIDEO_MUTED = IBinder.FIRST_CALL_TRANSACTION + 59

    // Signal callbacks (:webrtc -> main process)
    const val CB_SEND_CALL_MESSAGE = IBinder.FIRST_CALL_TRANSACTION + 0
    const val CB_IDENTITY_KEYS = IBinder.FIRST_CALL_TRANSACTION + 1
    const val CB_ICE_SERVERS = IBinder.FIRST_CALL_TRANSACTION + 2
    const val CB_REMOTE_VIDEO = IBinder.FIRST_CALL_TRANSACTION + 3
    const val CB_REMOTE_SCREEN_SHARE = IBinder.FIRST_CALL_TRANSACTION + 4
    const val CB_CALL_STATE_CHANGED = IBinder.FIRST_CALL_TRANSACTION + 5
    const val CB_HTTP_REQUEST = IBinder.FIRST_CALL_TRANSACTION + 6
    const val CB_GROUP_MEMBERSHIP_PROOF = IBinder.FIRST_CALL_TRANSACTION + 7
    const val CB_GROUP_MEMBERS = IBinder.FIRST_CALL_TRANSACTION + 8
    const val CB_GROUP_STATE_CHANGED = IBinder.FIRST_CALL_TRANSACTION + 9
    const val CB_GROUP_ENDED = IBinder.FIRST_CALL_TRANSACTION + 10

    const val MSG_KIND_OFFER = 1
    const val MSG_KIND_ANSWER = 2
    const val MSG_KIND_ICE = 3
    const val MSG_KIND_HANGUP = 4
    const val MSG_KIND_BUSY = 5

    const val HANGUP_NORMAL = 0
    const val HANGUP_ACCEPTED = 1
    const val HANGUP_DECLINED = 2
    const val HANGUP_BUSY = 3
    const val HANGUP_NEED_PERMISSION = 4

    const val CALL_STATE_RINGING = 0
    const val CALL_STATE_CONNECTING = 1
    const val CALL_STATE_CONNECTED = 2
    const val CALL_STATE_ENDED = 3

    fun isWebRtcTransaction(code: Int): Boolean =
        code in TX_GV_INIT..TX_GV_CLOSE ||
            code in TX_WA_INIT..TX_WA_CLOSE ||
            code in TX_SIGNAL_ENSURE_INIT..TX_SIGNAL_GROUP_SET_VIDEO_MUTED

    fun Parcel.writeOptionalBytes(bytes: ByteArray?) {
        if (bytes == null) {
            writeInt(-1)
        } else {
            writeInt(bytes.size)
            writeByteArray(bytes)
        }
    }

    fun Parcel.readOptionalBytes(): ByteArray? {
        val len = readInt()
        if (len < 0) return null
        return createByteArray() ?: ByteArray(0)
    }

    fun Parcel.writeBytesList(items: List<ByteArray>) {
        writeInt(items.size)
        items.forEach { writeByteArray(it) }
    }

    fun Parcel.readBytesList(): List<ByteArray> {
        val count = readInt()
        return List(count) { createByteArray() ?: ByteArray(0) }
    }

    fun Parcel.writeStringList(items: Collection<String>) {
        writeInt(items.size)
        items.forEach { writeString(it) }
    }

    fun Parcel.readStringList(): List<String> {
        val count = readInt()
        return List(count) { readString().orEmpty() }
    }

    fun Parcel.writeOptionalSurface(surface: Surface?) {
        if (surface == null) {
            writeInt(0)
        } else {
            writeInt(1)
            surface.writeToParcel(this, 0)
        }
    }

    fun Parcel.readOptionalSurface(): Surface? {
        if (readInt() == 0) return null
        return Surface.CREATOR.createFromParcel(this)
    }

    fun Parcel.writeOptionalIntent(intent: Intent?) {
        if (intent == null) {
            writeInt(0)
        } else {
            writeInt(1)
            intent.writeToParcel(this, 0)
        }
    }

    fun Parcel.readOptionalIntent(): Intent? {
        if (readInt() == 0) return null
        return Intent.CREATOR.createFromParcel(this)
    }
}
