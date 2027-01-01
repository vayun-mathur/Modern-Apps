package com.vayunmathur.communicate.data.call

import android.app.Application
import com.vayunmathur.library.log.Log
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guarded JNI bridge to `libcommunicate_rtc.so` — the pure-Rust WebRTC audio + video + TURN +
 * Signal V4 + SCTP DataChannel engine (`str0m` + `dimpl` DTLS 1.2 + SRTP + STUN + RFC 5766 TURN +
 * adaptive audio jitter buffer + G.711 PCMU/PCMA + RFC 4733 DTMF + H.264 Constrained Baseline /
 * VP8 video tracks + RTCP PLI/FIR/NACK + TWCC/BWE + RTP CVO rotation).
 *
 * Strictly isolated to the `:webrtc` worker process on real Android ART (never loaded in the
 * main app process). Host JVM unit tests load the host cdylib from `build/rustHostLibs`.
 */
object CommunicateRtcNative {
    private const val TAG = "CommunicateRtcNative"

    const val CODEC_UNKNOWN = 0
    const val CODEC_OPUS = 1
    const val CODEC_PCMU = 2
    const val CODEC_PCMA = 3

    const val VIDEO_CODEC_UNKNOWN = 0
    const val VIDEO_CODEC_H264 = 1
    const val VIDEO_CODEC_VP8 = 2

    const val PULLED_TAG_OPUS = 1
    const val PULLED_TAG_PCM48 = 2
    const val PULLED_TAG_MISSING_OPUS = 3
    const val PULLED_TAG_SFU_OPUS_BATCH = 4

    const val VIDEO_HEADER_LEN = 12
    const val VIDEO_FLAG_KEYFRAME = 0x01

    /** One assembled incoming video frame pulled from `communicate_rtc`. */
    data class PulledVideoFrame(
        val codec: Int,
        val isKeyframe: Boolean,
        val rotationDeg: Int,
        val timestamp90kHz: Long,
        val data: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is PulledVideoFrame) return false
            return codec == other.codec &&
                isKeyframe == other.isKeyframe &&
                rotationDeg == other.rotationDeg &&
                timestamp90kHz == other.timestamp90kHz &&
                data.contentEquals(other.data)
        }

        override fun hashCode(): Int {
            var result = codec
            result = 31 * result + isKeyframe.hashCode()
            result = 31 * result + rotationDeg
            result = 31 * result + timestamp90kHz.hashCode()
            result = 31 * result + data.contentHashCode()
            return result
        }
    }

    /** Inbound Signal 1:1 SCTP DataChannel lifecycle / control event. */
    sealed interface SignalDataEvent {
        data object ChannelOpen : SignalDataEvent
        data class Connected(val callId: Long) : SignalDataEvent
        data class Accepted(val callId: Long) : SignalDataEvent
        data class Hangup(val callId: Long, val typeCode: Int, val deviceId: Int) : SignalDataEvent
        data class SenderStatus(
            val callId: Long,
            val videoEnabled: Boolean,
            val screenSharing: Boolean,
            val audioEnabled: Boolean?,
        ) : SignalDataEvent
        data class ReceiverStatus(val callId: Long, val maxBitrateBps: Long) : SignalDataEvent
        data object ChannelClosed : SignalDataEvent
    }

    /** Prepared Signal SFU HTTP v2 Join request payload (`Authorization` header + JSON body). */
    data class SfuJoinRequest(
        val authHeader: String,
        val bodyJson: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SfuJoinRequest) return false
            return authHeader == other.authHeader && bodyJson.contentEquals(other.bodyJson)
        }

        override fun hashCode(): Int = 31 * authHeader.hashCode() + bodyJson.contentHashCode()
    }

    /** Inbound Signal Group Call SFU lifecycle / participant / speaker event. */
    sealed interface SfuEvent {
        data class Joined(val demuxId: Long, val eraId: String) : SfuEvent
        data class ParticipantsChanged(val count: Int) : SfuEvent
        data class SpeakerChanged(val demuxId: Long) : SfuEvent
        data class PeerMediaKey(val demuxId: Long, val ratchetCounter: Int) : SfuEvent
        data class Left(val reason: String) : SfuEvent
        data class Error(val message: String) : SfuEvent
    }

    private val loaded = AtomicBoolean(false)

    /** True once `libcommunicate_rtc.so` has been loaded in this process. */
    val isLoaded: Boolean get() = loaded.get()

    /**
     * Load `libcommunicate_rtc.so` idempotently. On real Android ART this fails closed unless
     * invoked inside the dedicated `:webrtc` process.
     */
    fun ensureLoaded(): Boolean {
        if (WebRtcInit.isAndroidArtRuntime) {
            val processName = runCatching { Application.getProcessName() }.getOrNull()
            check(WebRtcInit.isWebRtcProcessName(processName)) {
                "CommunicateRtcNative may only run in the :webrtc process"
            }
        }
        if (loaded.get()) return true
        return synchronized(this) {
            if (loaded.get()) {
                true
            } else {
                try {
                    System.loadLibrary("communicate_rtc")
                    loaded.set(true)
                    true
                } catch (expected: UnsatisfiedLinkError) {
                    Log.error(TAG, "Failed to load libcommunicate_rtc.so", expected)
                    throw expected
                }
            }
        }
    }

    /** Create a new native WebRTC audio-only session and return its positive handle. */
    fun createSession(stunUrls: List<String>, loopbackOnly: Boolean = false): Long =
        createSession(stunUrls, loopbackOnly, enableVideo = false)

    /** Create a new native WebRTC audio (+ optional video / TURN / DataChannel) session. */
    fun createSession(
        stunUrls: List<String>,
        loopbackOnly: Boolean = false,
        enableVideo: Boolean,
        turnServers: List<TurnServerSpec> = emptyList(),
        useRelayOnly: Boolean = false,
        enableDataChannel: Boolean = false,
        disableFingerprintVerification: Boolean = false,
    ): Long {
        ensureLoaded()
        val urls = stunUrls.joinToString("\n")
        val handle = if (turnServers.isNotEmpty() || useRelayOnly || enableDataChannel || disableFingerprintVerification) {
            val turnLines = turnServers.joinToString("\n") { "${it.url}\t${it.username}\t${it.password}" }
            nativeCreateSessionFull(
                urls,
                turnLines,
                loopbackOnly,
                enableVideo,
                useRelayOnly,
                enableDataChannel,
                disableFingerprintVerification,
            )
        } else if (enableVideo) {
            nativeCreateSessionWithConfig(urls, loopbackOnly, true)
        } else {
            nativeCreateSession(urls, loopbackOnly)
        }
        check(handle > 0L) { "communicate_rtc: failed to create native session" }
        return handle
    }

    /** Gather ICE candidates (`GATHER_ONCE`) and return a complete SDP offer. */
    fun createOffer(handle: Long): String {
        ensureLoaded()
        return checkNotNull(nativeCreateOffer(handle)) { "communicate_rtc: createOffer failed" }
    }

    /** Apply a remote SDP answer to the session's pending offer. */
    fun setRemoteAnswer(handle: Long, sdp: String) {
        ensureLoaded()
        val rc = nativeSetRemoteAnswer(handle, sdp)
        check(rc == 0) { "communicate_rtc: setRemoteAnswer failed ($rc)" }
    }

    /** Apply a remote SDP offer, gather candidates, and return the complete SDP answer. */
    fun setRemoteOfferCreateAnswer(handle: Long, remoteSdp: String): String {
        ensureLoaded()
        return checkNotNull(nativeSetRemoteOfferCreateAnswer(handle, remoteSdp)) {
            "communicate_rtc: setRemoteOfferCreateAnswer failed"
        }
    }

    /** Add a remote trickle ICE candidate string (`candidate:...` or `a=candidate:...`). */
    fun addIceCandidate(handle: Long, candidate: String) {
        ensureLoaded()
        val rc = nativeAddIceCandidate(handle, candidate)
        check(rc == 0) { "communicate_rtc: addIceCandidate failed ($rc)" }
    }

    /** Drain newly gathered local ICE candidate strings (`candidate:...`) for trickle ICE signaling. */
    fun pollLocalIceCandidates(handle: Long): List<String> {
        if (!loaded.get() || handle <= 0L) return emptyList()
        val joined = nativePollLocalIceCandidates(handle) ?: return emptyList()
        return joined.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    }

    // ---- Signal 1:1 V4 Signaling & SCTP DataChannel ----

    /** Create an opaque RingRTC `signaling.Offer { v4 }` protobuf byte array. */
    fun createSignalOfferV4(handle: Long, maxBitrateBps: Long = DEFAULT_MAX_BITRATE_BPS): ByteArray {
        ensureLoaded()
        return checkNotNull(nativeCreateSignalOfferV4(handle, maxBitrateBps)) {
            "communicate_rtc: createSignalOfferV4 failed"
        }
    }

    /** Accept an opaque RingRTC `signaling.Offer { v4 }` and return opaque `signaling.Answer { v4 }`. */
    fun acceptSignalOfferCreateAnswerV4(
        handle: Long,
        offerOpaque: ByteArray,
        localIdentityKey: ByteArray,
        remoteIdentityKey: ByteArray,
        maxBitrateBps: Long = DEFAULT_MAX_BITRATE_BPS,
    ): ByteArray {
        ensureLoaded()
        return checkNotNull(
            nativeAcceptSignalOfferCreateAnswerV4(
                handle,
                offerOpaque,
                localIdentityKey,
                remoteIdentityKey,
                maxBitrateBps,
            ),
        ) { "communicate_rtc: acceptSignalOfferCreateAnswerV4 failed" }
    }

    /** Accept an opaque RingRTC `signaling.Answer { v4 }` with identity keys. */
    fun acceptSignalAnswerV4(
        handle: Long,
        answerOpaque: ByteArray,
        localIdentityKey: ByteArray,
        remoteIdentityKey: ByteArray,
    ): Boolean {
        if (!loaded.get() || handle <= 0L) return false
        return nativeAcceptSignalAnswerV4(handle, answerOpaque, localIdentityKey, remoteIdentityKey) == 0
    }

    /** Add a remote opaque RingRTC `signaling.IceCandidate` protobuf blob. */
    fun addSignalIceCandidate(handle: Long, opaque: ByteArray): Boolean {
        if (!loaded.get() || handle <= 0L || opaque.isEmpty()) return false
        return nativeAddSignalIceCandidate(handle, opaque) == 0
    }

    /** Drain newly gathered local ICE candidates encoded as opaque RingRTC `signaling.IceCandidate` blobs. */
    fun pollSignalLocalIceCandidates(handle: Long): List<ByteArray> {
        if (!loaded.get() || handle <= 0L) return emptyList()
        val raw = nativePollSignalIceCandidates(handle) ?: return emptyList()
        return unpackLengthPrefixedBlobs(raw)
    }

    /** Send an encoded RingRTC `rtp_data.Message` protobuf over the Signal SCTP DataChannel. */
    fun sendSignalDataMessage(handle: Long, encodedProto: ByteArray): Boolean {
        if (!loaded.get() || handle <= 0L || encodedProto.isEmpty()) return false
        return nativeSendSignalDataMessage(handle, encodedProto) == 0
    }

    /** Poll the next inbound Signal SCTP DataChannel event, or null when queue is empty. */
    fun pollSignalDataEvent(handle: Long): SignalDataEvent? {
        if (!loaded.get() || handle <= 0L) return null
        val raw = nativePollSignalDataEvent(handle) ?: return null
        return parsePackedDataEvent(raw)
    }

    /** True once the Signal SCTP DataChannel is open. */
    fun isDataChannelOpen(handle: Long): Boolean {
        if (!loaded.get() || handle <= 0L) return false
        return nativeIsDataChannelOpen(handle)
    }

    // ---- Media (Audio + Video + DTMF) ----

    /** Push one outgoing 20 ms audio frame (Opus bytes when [isPcm48] is false, else 48 kHz LE PCM). */
    fun pushOutgoingAudio(handle: Long, data: ByteArray, isPcm48: Boolean): Boolean {
        if (!loaded.get()) return false
        return nativePushOutgoingAudio(handle, data, isPcm48) == 0
    }

    /** Pull the next incoming 20 ms audio frame prefixed with a 1-byte tag, or null while buffering. */
    fun pullIncomingAudio(handle: Long): ByteArray? {
        if (!loaded.get()) return null
        return nativePullIncomingAudio(handle)
    }

    /** Push one outgoing encoded video frame (Annex-B H.264 or VP8) with 90 kHz RTP timestamp and CVO rotation. */
    fun pushOutgoingVideo(
        handle: Long,
        data: ByteArray,
        timestamp90kHz: Long,
        isKeyframe: Boolean,
        rotationDeg: Int = 0,
    ): Boolean {
        if (!loaded.get() || handle <= 0L || data.isEmpty()) return false
        return nativePushOutgoingVideo(handle, data, timestamp90kHz, isKeyframe, rotationDeg) == 0
    }

    /** Pull the next assembled incoming video frame (Annex-B H.264 or VP8), or null when empty. */
    fun pullIncomingVideo(handle: Long): PulledVideoFrame? {
        if (!loaded.get() || handle <= 0L) return null
        val raw = nativePullIncomingVideo(handle) ?: return null
        return parsePackedVideoFrame(raw)
    }

    /** Atomically consume any pending remote keyframe request (RTCP PLI/FIR). */
    fun pollKeyframeRequest(handle: Long): Boolean {
        if (!loaded.get() || handle <= 0L) return false
        return nativePollKeyframeRequest(handle)
    }

    /** Latest TWCC/REMB egress bitrate estimate in bits/second, or `-1L` if unavailable. */
    fun egressBitrateBps(handle: Long): Long {
        if (!loaded.get() || handle <= 0L) return -1L
        return nativeEgressBitrateBps(handle)
    }

    /** Send an RTCP PLI (or FIR fallback) requesting a keyframe from the remote video sender. */
    fun requestRemoteKeyframe(handle: Long): Boolean {
        if (!loaded.get() || handle <= 0L) return false
        return nativeRequestRemoteKeyframe(handle) == 0
    }

    /** Enable or pause outgoing RTP video transmission. */
    fun setVideoEnabled(handle: Long, enabled: Boolean) {
        if (!loaded.get() || handle <= 0L) return
        nativeSetVideoEnabled(handle, enabled)
    }

    /** Return the negotiated primary video codec constant (`VIDEO_CODEC_*`). */
    fun negotiatedVideoCodec(handle: Long): Int {
        if (!loaded.get() || handle <= 0L) return VIDEO_CODEC_UNKNOWN
        return nativeNegotiatedVideoCodec(handle)
    }

    /** Enqueue RFC 4733 DTMF digits (`0-9`, `*`, `#`, `A-D`). */
    fun sendDtmf(handle: Long, digits: String) {
        if (!loaded.get()) return
        nativeSendDtmf(handle, digits)
    }

    /** Mute or unmute outgoing RTP audio transmission. */
    fun setMuted(handle: Long, muted: Boolean) {
        if (!loaded.get()) return
        nativeSetMuted(handle, muted)
    }

    /** Return the negotiated primary audio codec constant (`CODEC_*`). */
    fun negotiatedCodec(handle: Long): Int {
        if (!loaded.get()) return CODEC_UNKNOWN
        return nativeNegotiatedCodec(handle)
    }

    /** True once ICE + DTLS 1.2 have completed and SRTP keys are active. */
    fun isConnected(handle: Long): Boolean {
        if (!loaded.get()) return false
        return nativeIsConnected(handle)
    }

    /** Close the native session and join its driver thread. */
    fun closeSession(handle: Long) {
        if (!loaded.get() || handle <= 0L) return
        nativeCloseSession(handle)
    }

    // ---- Signal Group Call SFU (pure-Rust DHE-SRTP + per-frame E2EE + MRP) ----

    /** Create a new Signal Group Call SFU session handle. */
    fun sfuCreate(localAci: String, groupId: ByteArray, loopbackOnly: Boolean = false): Long {
        ensureLoaded()
        val handle = nativeSfuCreate(localAci, groupId, loopbackOnly)
        check(handle > 0L) { "communicate_rtc: failed to create SFU session" }
        return handle
    }

    /** Build Signal SFU HTTP v2 Join request (`Authorization` header + JSON body). */
    fun sfuBuildJoinRequest(handle: Long, membershipProof: ByteArray): SfuJoinRequest? {
        if (!loaded.get() || handle <= 0L || membershipProof.isEmpty()) return null
        val raw = nativeSfuBuildJoinRequest(handle, membershipProof) ?: return null
        return parseSfuJoinRequest(raw)
    }

    /** Apply Signal SFU HTTP v2 Join response JSON and start the SFU ICE/SRTP/MRP loop. */
    fun sfuApplyJoinResponse(handle: Long, responseJson: ByteArray, tlsProxyAddr: String? = null): Boolean {
        if (!loaded.get() || handle <= 0L || responseJson.isEmpty()) return false
        return nativeSfuApplyJoinResponse(handle, responseJson, tlsProxyAddr) == 0
    }

    /** Update known group membership (`ACI` UUID + zkgroup ciphertext) for `demux_id` resolution. */
    fun sfuSetGroupMembers(handle: Long, members: List<Pair<UUID, ByteArray>>): Boolean {
        if (!loaded.get() || handle <= 0L) return false
        return nativeSfuSetGroupMembers(handle, packGroupMembers(members)) == 0
    }

    /** Mute or unmute local outgoing SFU audio. */
    fun sfuSetMuted(handle: Long, muted: Boolean) {
        if (!loaded.get() || handle <= 0L) return
        nativeSfuSetMuted(handle, muted)
    }

    /** Push one local 20 ms Opus (or PCM16) audio frame for per-frame E2EE + SFU hop SRTP send. */
    fun sfuPushAudio(handle: Long, data: ByteArray, isPcm16: Boolean = false): Boolean {
        if (!loaded.get() || handle <= 0L || data.isEmpty()) return false
        return nativeSfuPushAudio(handle, data, isPcm16) == 0
    }

    /** Pull next 20 ms mixed PCM16 (tag 2) or multi-participant Opus batch (tag 4), or null. */
    fun sfuPullMixedAudio(handle: Long): ByteArray? {
        if (!loaded.get() || handle <= 0L) return null
        return nativeSfuPullMixedAudio(handle)
    }

    /** Poll the next Signal Group SFU lifecycle / roster / speaker event, or null. */
    fun sfuPollEvent(handle: Long): SfuEvent? {
        if (!loaded.get() || handle <= 0L) return null
        val raw = nativeSfuPollEvent(handle) ?: return null
        return parseSfuEvent(raw)
    }

    /** Send SFU Leave + Leaving messages and stop outgoing media. */
    fun sfuLeave(handle: Long) {
        if (!loaded.get() || handle <= 0L) return
        nativeSfuLeave(handle)
    }

    /** Close the SFU session, join its worker thread, and release its handle. */
    fun sfuClose(handle: Long) {
        if (!loaded.get() || handle <= 0L) return
        nativeSfuClose(handle)
    }

    /** Parse packed `[auth_len:u32 BE || auth_utf8 || json_body]` returned by `nativeSfuBuildJoinRequest`. */
    fun parseSfuJoinRequest(raw: ByteArray): SfuJoinRequest? {
        if (raw.size < 4) return null
        val authLen = ByteBuffer.wrap(raw, 0, 4).order(ByteOrder.BIG_ENDIAN).int
        if (authLen < 0 || 4 + authLen > raw.size) return null
        val auth = String(raw, 4, authLen, Charsets.UTF_8)
        val body = raw.copyOfRange(4 + authLen, raw.size)
        return SfuJoinRequest(authHeader = auth, bodyJson = body)
    }

    /** Parse a compact big-endian JNI SFU event produced by `sfu_stun::pack_sfu_event`. */
    fun parseSfuEvent(raw: ByteArray): SfuEvent? {
        if (raw.isEmpty()) return null
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        return when (bb.get().toInt() and BYTE_MASK) {
            1 -> if (bb.remaining() >= 6) {
                val demux = bb.int.toLong() and 0xFFFF_FFFFL
                val len = bb.short.toInt() and SHORT_MASK
                if (bb.remaining() < len) return null
                val era = ByteArray(len).also { bb.get(it) }.toString(Charsets.UTF_8)
                SfuEvent.Joined(demux, era)
            } else {
                null
            }
            2 -> if (bb.remaining() >= 4) SfuEvent.ParticipantsChanged(bb.int) else null
            3 -> if (bb.remaining() >= 4) SfuEvent.SpeakerChanged(bb.int.toLong() and 0xFFFF_FFFFL) else null
            4 -> if (bb.remaining() >= 5) {
                SfuEvent.PeerMediaKey(bb.int.toLong() and 0xFFFF_FFFFL, bb.get().toInt() and BYTE_MASK)
            } else {
                null
            }
            5 -> readShortString(bb)?.let { SfuEvent.Left(it) }
            6 -> readShortString(bb)?.let { SfuEvent.Error(it) }
            else -> null
        }
    }

    /** Pack `(UUID, ciphertext)` group members for `nativeSfuSetGroupMembers`. */
    fun packGroupMembers(members: List<Pair<UUID, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        val countBuf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(members.size).array()
        out.write(countBuf)
        for ((uuid, ct) in members) {
            val capped = ct.size.coerceAtMost(SHORT_MASK)
            val hdr = ByteBuffer.allocate(18).order(ByteOrder.BIG_ENDIAN)
                .putLong(uuid.mostSignificantBits)
                .putLong(uuid.leastSignificantBits)
                .putShort(capped.toShort())
                .array()
            out.write(hdr)
            out.write(ct, 0, capped)
        }
        return out.toByteArray()
    }

    private fun readShortString(bb: ByteBuffer): String? {
        if (bb.remaining() < 2) return null
        val len = bb.short.toInt() and SHORT_MASK
        if (bb.remaining() < len) return null
        return ByteArray(len).also { bb.get(it) }.toString(Charsets.UTF_8)
    }

    // ---- Pure-Kotlin wire helpers ----

    /** Parse the 12-byte big-endian JNI video frame packet produced by `communicate_rtc`. */
    fun parsePackedVideoFrame(raw: ByteArray): PulledVideoFrame? {
        if (raw.size < VIDEO_HEADER_LEN) return null
        val codec = raw[0].toInt() and BYTE_MASK
        if (codec != VIDEO_CODEC_H264 && codec != VIDEO_CODEC_VP8) return null
        val flags = raw[1].toInt() and BYTE_MASK
        val bb = ByteBuffer.wrap(raw, 2, VIDEO_HEADER_LEN - 2).order(ByteOrder.BIG_ENDIAN)
        val rotationDeg = bb.short.toInt() and SHORT_MASK
        val timestamp90kHz = bb.long
        val payload = raw.copyOfRange(VIDEO_HEADER_LEN, raw.size)
        return PulledVideoFrame(
            codec = codec,
            isKeyframe = (flags and VIDEO_FLAG_KEYFRAME) != 0,
            rotationDeg = rotationDeg,
            timestamp90kHz = timestamp90kHz,
            data = payload,
        )
    }

    /** Parse a compact big-endian JNI DataChannel event produced by `signal_dc::pack_dc_event`. */
    fun parsePackedDataEvent(raw: ByteArray): SignalDataEvent? {
        if (raw.isEmpty()) return null
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        return when (bb.get().toInt() and BYTE_MASK) {
            1 -> SignalDataEvent.ChannelOpen
            2 -> if (raw.size >= 9) SignalDataEvent.Connected(bb.long) else null
            3 -> if (raw.size >= 9) SignalDataEvent.Accepted(bb.long) else null
            4 -> if (raw.size >= 14) {
                SignalDataEvent.Hangup(bb.long, bb.get().toInt() and BYTE_MASK, bb.int)
            } else {
                null
            }
            5 -> if (raw.size >= 10) {
                val id = bb.long
                val flags = bb.get().toInt() and BYTE_MASK
                SignalDataEvent.SenderStatus(
                    callId = id,
                    videoEnabled = (flags and 0x01) != 0,
                    screenSharing = (flags and 0x02) != 0,
                    audioEnabled = if ((flags and 0x04) != 0) (flags and 0x08) != 0 else null,
                )
            } else {
                null
            }
            6 -> if (raw.size >= 17) SignalDataEvent.ReceiverStatus(bb.long, bb.long) else null
            7 -> SignalDataEvent.ChannelClosed
            else -> null
        }
    }

    /** Encode RingRTC `rtp_data.Message` protobuf bytes for `Connected`, `Accepted`, `Hangup`, or `SenderStatus`. */
    fun encodeSignalConnected(callId: Long, seqnum: Long? = null): ByteArray =
        encodeDcEnvelope(fieldNum = 6, sub = encodeVarintField(1, callId), seqnum = seqnum)

    fun encodeSignalAccepted(callId: Long, seqnum: Long? = null): ByteArray =
        encodeDcEnvelope(fieldNum = 1, sub = encodeVarintField(1, callId), seqnum = seqnum)

    fun encodeSignalHangup(callId: Long, typeCode: Int, deviceId: Int, seqnum: Long? = null): ByteArray {
        val sub = ByteArrayOutputStream().apply {
            writeVarintField(1, callId)
            writeVarintField(2, typeCode.toLong())
            writeVarintField(3, deviceId.toLong() and 0xFFFF_FFFFL)
        }.toByteArray()
        return encodeDcEnvelope(fieldNum = 2, sub = sub, seqnum = seqnum)
    }

    fun encodeSignalSenderStatus(
        callId: Long,
        videoEnabled: Boolean,
        screenSharing: Boolean,
        audioEnabled: Boolean? = null,
        seqnum: Long? = null,
    ): ByteArray {
        val sub = ByteArrayOutputStream().apply {
            writeVarintField(1, callId)
            writeVarintField(2, if (videoEnabled) 1L else 0L)
            writeVarintField(3, if (screenSharing) 1L else 0L)
            if (audioEnabled != null) writeVarintField(4, if (audioEnabled) 1L else 0L)
        }.toByteArray()
        return encodeDcEnvelope(fieldNum = 3, sub = sub, seqnum = seqnum)
    }

    private fun unpackLengthPrefixedBlobs(raw: ByteArray): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        while (bb.remaining() >= 4) {
            val len = bb.int
            if (len < 0 || len > bb.remaining()) break
            val item = ByteArray(len)
            bb.get(item)
            out.add(item)
        }
        return out
    }

    private fun encodeDcEnvelope(fieldNum: Int, sub: ByteArray, seqnum: Long?): ByteArray =
        ByteArrayOutputStream().apply {
            writeVarint((fieldNum.toLong() shl 3) or 2L)
            writeVarint(sub.size.toLong())
            write(sub)
            if (seqnum != null) writeVarintField(4, seqnum)
        }.toByteArray()

    private fun encodeVarintField(fieldNum: Int, value: Long): ByteArray =
        ByteArrayOutputStream().apply { writeVarintField(fieldNum, value) }.toByteArray()

    private fun ByteArrayOutputStream.writeVarintField(fieldNum: Int, value: Long) {
        writeVarint(fieldNum.toLong() shl 3)
        writeVarint(value)
    }

    private fun ByteArrayOutputStream.writeVarint(initial: Long) {
        var v = initial
        while (true) {
            val low = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v == 0L) {
                write(low)
                break
            }
            write(low or 0x80)
        }
    }

    private const val BYTE_MASK = 0xFF
    private const val SHORT_MASK = 0xFFFF
    private const val DEFAULT_MAX_BITRATE_BPS = 2_500_000L

    @JvmStatic private external fun nativeCreateSession(stunUrlsNewline: String, loopbackOnly: Boolean): Long
    @JvmStatic private external fun nativeCreateSessionWithConfig(
        stunUrlsNewline: String,
        loopbackOnly: Boolean,
        enableVideo: Boolean,
    ): Long
    @JvmStatic private external fun nativeCreateSessionFull(
        stunUrlsNewline: String,
        turnSpecsNewline: String,
        loopbackOnly: Boolean,
        enableVideo: Boolean,
        useRelayOnly: Boolean,
        enableDataChannel: Boolean,
        disableFingerprintVerification: Boolean,
    ): Long
    @JvmStatic private external fun nativeCreateOffer(handle: Long): String?
    @JvmStatic private external fun nativeSetRemoteAnswer(handle: Long, sdp: String): Int
    @JvmStatic private external fun nativeSetRemoteOfferCreateAnswer(handle: Long, remoteSdp: String): String?
    @JvmStatic private external fun nativeAddIceCandidate(handle: Long, candidate: String): Int
    @JvmStatic private external fun nativePollLocalIceCandidates(handle: Long): String?
    @JvmStatic private external fun nativeCreateSignalOfferV4(handle: Long, maxBitrateBps: Long): ByteArray?
    @JvmStatic private external fun nativeAcceptSignalOfferCreateAnswerV4(
        handle: Long,
        offerOpaque: ByteArray,
        localIdentityKey: ByteArray,
        remoteIdentityKey: ByteArray,
        maxBitrateBps: Long,
    ): ByteArray?
    @JvmStatic private external fun nativeAcceptSignalAnswerV4(
        handle: Long,
        answerOpaque: ByteArray,
        localIdentityKey: ByteArray,
        remoteIdentityKey: ByteArray,
    ): Int
    @JvmStatic private external fun nativeAddSignalIceCandidate(handle: Long, opaque: ByteArray): Int
    @JvmStatic private external fun nativePollSignalIceCandidates(handle: Long): ByteArray?
    @JvmStatic private external fun nativeSendSignalDataMessage(handle: Long, encoded: ByteArray): Int
    @JvmStatic private external fun nativePollSignalDataEvent(handle: Long): ByteArray?
    @JvmStatic private external fun nativeIsDataChannelOpen(handle: Long): Boolean
    @JvmStatic private external fun nativePushOutgoingAudio(handle: Long, data: ByteArray, isPcm48: Boolean): Int
    @JvmStatic private external fun nativePullIncomingAudio(handle: Long): ByteArray?
    @JvmStatic private external fun nativePushOutgoingVideo(
        handle: Long,
        data: ByteArray,
        timestamp90kHz: Long,
        isKeyframe: Boolean,
        rotationDeg: Int,
    ): Int
    @JvmStatic private external fun nativePullIncomingVideo(handle: Long): ByteArray?
    @JvmStatic private external fun nativePollKeyframeRequest(handle: Long): Boolean
    @JvmStatic private external fun nativeEgressBitrateBps(handle: Long): Long
    @JvmStatic private external fun nativeRequestRemoteKeyframe(handle: Long): Int
    @JvmStatic private external fun nativeSetVideoEnabled(handle: Long, enabled: Boolean): Int
    @JvmStatic private external fun nativeNegotiatedVideoCodec(handle: Long): Int
    @JvmStatic private external fun nativeSendDtmf(handle: Long, digits: String): Int
    @JvmStatic private external fun nativeSetMuted(handle: Long, muted: Boolean): Int
    @JvmStatic private external fun nativeNegotiatedCodec(handle: Long): Int
    @JvmStatic private external fun nativeIsConnected(handle: Long): Boolean
    @JvmStatic private external fun nativeCloseSession(handle: Long): Int
    @JvmStatic private external fun nativeSfuCreate(
        localAci: String,
        groupId: ByteArray,
        loopbackOnly: Boolean,
    ): Long
    @JvmStatic private external fun nativeSfuBuildJoinRequest(handle: Long, membershipProof: ByteArray): ByteArray?
    @JvmStatic private external fun nativeSfuApplyJoinResponse(
        handle: Long,
        responseJson: ByteArray,
        tlsProxyAddr: String?,
    ): Int
    @JvmStatic private external fun nativeSfuSetGroupMembers(handle: Long, packedMembers: ByteArray): Int
    @JvmStatic private external fun nativeSfuSetMuted(handle: Long, muted: Boolean): Int
    @JvmStatic private external fun nativeSfuPushAudio(handle: Long, data: ByteArray, isPcm16: Boolean): Int
    @JvmStatic private external fun nativeSfuPullMixedAudio(handle: Long): ByteArray?
    @JvmStatic private external fun nativeSfuPollEvent(handle: Long): ByteArray?
    @JvmStatic private external fun nativeSfuLeave(handle: Long): Int
    @JvmStatic private external fun nativeSfuClose(handle: Long): Int
}
