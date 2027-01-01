package com.vayunmathur.communicate.data.signal.call

import com.google.protobuf.ByteString
import org.whispersystems.signalservice.internal.push.SignalServiceProtos

/** Pure-Kotlin Signal 1:1 call hangup reason matching Signal's `CallMessage.Hangup.Type`. */
enum class SignalHangupType(val wireCode: Int) {
    NORMAL(0),
    ACCEPTED(1),
    DECLINED(2),
    BUSY(3),
    NEED_PERMISSION(4),
    ;

    companion object {
        fun fromWireCode(code: Int): SignalHangupType = entries.firstOrNull { it.wireCode == code } ?: NORMAL
    }
}

/** Pure-Kotlin Signal 1:1 call media type (`AUDIO_CALL` or `VIDEO_CALL`). */
enum class SignalCallMediaType {
    AUDIO_CALL,
    VIDEO_CALL,
}

/**
 * The signaling messages a 1:1 Signal call exchanges over chat signaling.
 *
 * Offers, answers and ICE updates carry **opaque** bytes — `signaling.Offer` / `signaling.Answer`
 * (`ConnectionParametersV4`) and `signaling.IceCandidate` (`IceCandidateV3`) protobufs built and
 * parsed by pure-Rust `communicate_rtc`. The legacy `sdp` fields are `reserved` in the proto.
 */
sealed interface SignalCallMessage {
    val callId: Long

    /** A call offer: opaque V4 protobuf blob and whether video is offered. */
    data class Offer(override val callId: Long, val opaque: ByteArray, val video: Boolean) : SignalCallMessage
    /** A call answer: opaque V4 protobuf blob. */
    data class Answer(override val callId: Long, val opaque: ByteArray) : SignalCallMessage
    /** ICE candidates for a call, as opaque `signaling.IceCandidate` protobuf blobs. */
    data class Ice(override val callId: Long, val candidates: List<ByteArray>) : SignalCallMessage
    /** A call hangup, with the hangup kind and originating device id. */
    data class Hangup(
        override val callId: Long,
        val type: SignalHangupType,
        val deviceId: Int,
    ) : SignalCallMessage
    /** The callee is busy. */
    data class Busy(override val callId: Long) : SignalCallMessage
}

/**
 * Wrap a call message in a `Content`. [destinationDeviceId] is application-level addressing, not
 * transport routing — the server fans out to every device regardless, and the recipient drops messages
 * whose `destinationDeviceId` is not theirs. Broadcast messages simply omit it.
 */
fun SignalCallMessage.toContent(destinationDeviceId: Int?): SignalServiceProtos.Content {
    val call = SignalServiceProtos.CallMessage.newBuilder()
    when (this) {
        is SignalCallMessage.Offer -> call.setOffer(
            SignalServiceProtos.CallMessage.Offer.newBuilder()
                .setId(callId)
                .setType(
                    if (video) {
                        SignalServiceProtos.CallMessage.Offer.Type.OFFER_VIDEO_CALL
                    } else {
                        SignalServiceProtos.CallMessage.Offer.Type.OFFER_AUDIO_CALL
                    },
                )
                .setOpaque(ByteString.copyFrom(opaque)),
        )
        is SignalCallMessage.Answer -> call.setAnswer(
            SignalServiceProtos.CallMessage.Answer.newBuilder()
                .setId(callId)
                .setOpaque(ByteString.copyFrom(opaque)),
        )
        is SignalCallMessage.Ice -> candidates.forEach { candidate ->
            call.addIceUpdate(
                SignalServiceProtos.CallMessage.IceUpdate.newBuilder()
                    .setId(callId)
                    .setOpaque(ByteString.copyFrom(candidate)),
            )
        }
        is SignalCallMessage.Hangup -> call.setHangup(
            SignalServiceProtos.CallMessage.Hangup.newBuilder()
                .setId(callId)
                .setType(type.toProto())
                .setDeviceId(deviceId),
        )
        is SignalCallMessage.Busy -> call.setBusy(
            SignalServiceProtos.CallMessage.Busy.newBuilder().setId(callId),
        )
    }
    if (destinationDeviceId != null) call.setDestinationDeviceId(destinationDeviceId)
    return SignalServiceProtos.Content.newBuilder().setCallMessage(call).build()
}

fun SignalHangupType.toProto(): SignalServiceProtos.CallMessage.Hangup.Type = when (this) {
    SignalHangupType.NORMAL -> SignalServiceProtos.CallMessage.Hangup.Type.HANGUP_NORMAL
    SignalHangupType.ACCEPTED -> SignalServiceProtos.CallMessage.Hangup.Type.HANGUP_ACCEPTED
    SignalHangupType.DECLINED -> SignalServiceProtos.CallMessage.Hangup.Type.HANGUP_DECLINED
    SignalHangupType.BUSY -> SignalServiceProtos.CallMessage.Hangup.Type.HANGUP_BUSY
    SignalHangupType.NEED_PERMISSION -> SignalServiceProtos.CallMessage.Hangup.Type.HANGUP_NEED_PERMISSION
}

fun SignalServiceProtos.CallMessage.Hangup.Type.toSignalHangupType(): SignalHangupType = when (this) {
    SignalServiceProtos.CallMessage.Hangup.Type.HANGUP_NORMAL -> SignalHangupType.NORMAL
    SignalServiceProtos.CallMessage.Hangup.Type.HANGUP_ACCEPTED -> SignalHangupType.ACCEPTED
    SignalServiceProtos.CallMessage.Hangup.Type.HANGUP_DECLINED -> SignalHangupType.DECLINED
    SignalServiceProtos.CallMessage.Hangup.Type.HANGUP_BUSY -> SignalHangupType.BUSY
    SignalServiceProtos.CallMessage.Hangup.Type.HANGUP_NEED_PERMISSION -> SignalHangupType.NEED_PERMISSION
}
