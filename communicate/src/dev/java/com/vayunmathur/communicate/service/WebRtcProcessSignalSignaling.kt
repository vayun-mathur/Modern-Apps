package com.vayunmathur.communicate.service

import android.os.IBinder
import android.os.Parcel
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.readOptionalBytes
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.readStringList
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.writeBytesList
import com.vayunmathur.communicate.data.signal.SignalRemoteCallBridge
import com.vayunmathur.communicate.data.signal.call.IdentityKeyPairBytes
import com.vayunmathur.communicate.data.signal.call.SignalCallManager
import com.vayunmathur.communicate.data.signal.call.SignalCallMessage
import com.vayunmathur.communicate.data.signal.call.SignalCallSignaling
import com.vayunmathur.communicate.data.signal.call.SignalGroupCallManager
import com.vayunmathur.library.log.Log
import org.signal.ringrtc.CallManager
import org.webrtc.PeerConnection
import java.util.UUID
import com.vayunmathur.communicate.data.call.WebRtcProcessContract as C

/**
 * `:webrtc`-side [SignalCallSignaling] proxy that forwards callbacks to the main process's
 * `SignalCallbackBinder` over Binder IPC.
 */
internal class BinderSignalCallSignaling(
    private val callbackProvider: () -> IBinder?,
) : SignalCallSignaling {

    override suspend fun sendCallMessage(
        aci: String,
        deviceId: Int?,
        message: SignalCallMessage,
        urgent: Boolean,
    ): Boolean = callBinder(
        C.CB_SEND_CALL_MESSAGE,
        fallback = false,
        write = { p ->
            p.writeString(aci)
            p.writeInt(deviceId ?: -1)
            p.writeInt(if (urgent) 1 else 0)
            p.writeLong(message.callId)
            when (message) {
                is SignalCallMessage.Offer -> {
                    p.writeInt(C.MSG_KIND_OFFER)
                    p.writeByteArray(message.opaque)
                    p.writeInt(if (message.video) 1 else 0)
                }
                is SignalCallMessage.Answer -> {
                    p.writeInt(C.MSG_KIND_ANSWER)
                    p.writeByteArray(message.opaque)
                }
                is SignalCallMessage.Ice -> {
                    p.writeInt(C.MSG_KIND_ICE)
                    p.writeBytesList(message.candidates)
                }
                is SignalCallMessage.Hangup -> {
                    p.writeInt(C.MSG_KIND_HANGUP)
                    p.writeInt(SignalRemoteCallBridge.hangupTypeToCode(message.type))
                    p.writeInt(message.deviceId)
                }
                is SignalCallMessage.Busy -> p.writeInt(C.MSG_KIND_BUSY)
            }
        },
        read = { it.readInt() != 0 },
    )

    override suspend fun identityKeys(aci: String): IdentityKeyPairBytes? = callBinder(
        C.CB_IDENTITY_KEYS,
        fallback = null,
        write = { it.writeString(aci) },
        read = { reply ->
            if (reply.readInt() == 0) {
                null
            } else {
                IdentityKeyPairBytes(
                    local = reply.createByteArray() ?: ByteArray(0),
                    remote = reply.createByteArray() ?: ByteArray(0),
                )
            }
        },
    )

    override suspend fun iceServers(): List<PeerConnection.IceServer> = callBinder(
        C.CB_ICE_SERVERS,
        fallback = emptyList(),
        write = {},
        read = { reply ->
            val count = reply.readInt()
            List(count) {
                val urls = reply.readStringList()
                val username = reply.readString()
                val password = reply.readString()
                val hostname = reply.readString()
                PeerConnection.IceServer.builder(urls).apply {
                    if (!username.isNullOrEmpty()) setUsername(username)
                    if (!password.isNullOrEmpty()) setPassword(password)
                    if (!hostname.isNullOrEmpty()) setHostname(hostname)
                }.createIceServer()
            }
        },
    )

    override fun onRemoteVideo(enabled: Boolean) {
        callBinder(C.CB_REMOTE_VIDEO, Unit, { it.writeInt(if (enabled) 1 else 0) }) {}
    }

    override fun onRemoteScreenShare(enabled: Boolean) {
        callBinder(C.CB_REMOTE_SCREEN_SHARE, Unit, { it.writeInt(if (enabled) 1 else 0) }) {}
    }

    override fun onCallStateChanged(
        aci: String,
        callId: Long,
        state: SignalCallManager.CallState,
        isVideo: Boolean,
    ) {
        callBinder(
            C.CB_CALL_STATE_CHANGED,
            Unit,
            {
                it.writeString(aci)
                it.writeLong(callId)
                it.writeInt(SignalRemoteCallBridge.callStateToCode(state))
                it.writeInt(if (isVideo) 1 else 0)
            },
        ) {}
    }

    private fun <T> callBinder(code: Int, fallback: T, write: (Parcel) -> Unit, read: (Parcel) -> T): T =
        transactCallback(callbackProvider(), code, fallback, write, read)
}

/**
 * `:webrtc`-side [SignalGroupCallManager.Signaling] proxy forwarding group callbacks to main.
 */
internal class BinderSignalGroupSignaling(
    private val callbackProvider: () -> IBinder?,
) : SignalGroupCallManager.Signaling {

    override suspend fun membershipProof(groupId: ByteArray): ByteArray? = transactCallback(
        callbackProvider(),
        C.CB_GROUP_MEMBERSHIP_PROOF,
        fallback = null,
        write = { it.writeByteArray(groupId) },
        read = { it.readOptionalBytes() },
    )

    override suspend fun groupMembers(groupId: ByteArray): List<Pair<UUID, ByteArray>> = transactCallback(
        callbackProvider(),
        C.CB_GROUP_MEMBERS,
        fallback = emptyList(),
        write = { it.writeByteArray(groupId) },
        read = { reply ->
            val count = reply.readInt()
            List(count) {
                val uuid = UUID.fromString(reply.readString().orEmpty())
                val ct = reply.createByteArray() ?: ByteArray(0)
                uuid to ct
            }
        },
    )

    override fun onGroupCallStateChanged(groupId: ByteArray, joined: Boolean, participants: Int) {
        transactCallback(
            callbackProvider(),
            C.CB_GROUP_STATE_CHANGED,
            Unit,
            {
                it.writeByteArray(groupId)
                it.writeInt(if (joined) 1 else 0)
                it.writeInt(participants)
            },
        ) {}
    }

    override fun onGroupCallEnded(groupId: ByteArray, reason: CallManager.CallEndReason?) {
        transactCallback(
            callbackProvider(),
            C.CB_GROUP_ENDED,
            Unit,
            {
                it.writeByteArray(groupId)
                it.writeString(reason?.name)
            },
        ) {}
    }
}

private fun <T> transactCallback(
    binder: IBinder?,
    code: Int,
    fallback: T,
    write: (Parcel) -> Unit,
    read: (Parcel) -> T,
): T {
    if (binder == null) return fallback
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    return try {
        data.writeInterfaceToken(C.SIGNAL_CALLBACK_DESCRIPTOR)
        write(data)
        if (!binder.transact(code, data, reply, 0)) return fallback
        if (reply.readInt() != C.STATUS_OK) return fallback
        read(reply)
    } catch (expected: Throwable) {
        Log.status("BinderSignalSignaling", "callback $code failed", expected)
        fallback
    } finally {
        data.recycle()
        reply.recycle()
    }
}
