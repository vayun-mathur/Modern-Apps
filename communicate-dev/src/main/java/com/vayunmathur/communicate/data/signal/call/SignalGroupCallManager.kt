package com.vayunmathur.communicate.data.signal.call

import android.content.Context
import com.vayunmathur.communicate.data.call.AndroidVoiceAudioEngine
import com.vayunmathur.communicate.data.call.CommunicateRtcNative
import com.vayunmathur.communicate.data.call.IceServerSpec
import com.vayunmathur.communicate.data.call.TurnTlsProxy
import com.vayunmathur.communicate.data.call.WebRtcInit
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocketFactory

/**
 * Pure-Rust Signal Group Call SFU manager driven by `communicate_rtc` (`sfu_*` JNI),
 * Kotlin `:library:network` [NetworkClient] HTTP v2 Join/Peek over Android OS TLS (`SignalTrust`),
 * [TurnTlsProxy] for SFU TLS media fallback, and [AndroidVoiceAudioEngine] (`OpusMediaCodec` +
 * multi-speaker mixing into one `AudioTrack`).
 */
class SignalGroupCallManager(
    private val appContext: Context,
    private val localAci: String,
    private val sslSocketFactory: () -> SSLSocketFactory?,
    private val signaling: Signaling,
) {
    /** What the group call needs from the app, and what it reports back. */
    interface Signaling {
        /** A fresh zkgroup membership proof for [groupId], or null if one cannot be obtained. */
        suspend fun membershipProof(groupId: ByteArray): ByteArray?

        /** The group's members, as ACI/ciphertext pairs. */
        suspend fun groupMembers(groupId: ByteArray): List<Pair<UUID, ByteArray>>

        fun onGroupCallStateChanged(groupId: ByteArray, joined: Boolean, participants: Int)

        fun onGroupCallEnded(groupId: ByteArray, reason: String?)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val polling = AtomicBoolean(false)

    @Volatile private var sfuHandle: Long = 0L
    @Volatile private var groupId: ByteArray? = null
    @Volatile private var cachedProof: ByteArray? = null
    @Volatile private var joined: Boolean = false
    @Volatile private var participantCount: Int = 0
    @Volatile private var audioMuted: Boolean = false
    @Volatile private var videoMuted: Boolean = true

    private var audioEngine: AndroidVoiceAudioEngine? = null
    private var tlsProxy: TurnTlsProxy? = null
    private var eventThread: Thread? = null

    /** Test seam: override SFU HTTPS base URL (defaults to `https://sfu.voip.signal.org`). */
    @Volatile var sfuBaseUrlForTest: String = SFU_URL

    /** Test seam: bind SFU UDP socket to `127.0.0.1` for deterministic loopback tests. */
    @Volatile var loopbackOnlyForTest: Boolean = false

    /** True while a group call session exists, whether or not media has joined yet. */
    val isActive: Boolean get() = sfuHandle > 0L

    /**
     * Create and connect a pure-Rust SFU group call session. Fetches group membership and
     * membership proof asynchronously and peeks the conference via Kotlin [NetworkClient].
     */
    fun connect(groupIdentifier: ByteArray): Boolean = synchronized(lock) {
        if (sfuHandle > 0L) {
            Log.status(TAG, "a group call is already active")
            return false
        }
        try {
            val handle = CommunicateRtcNative.sfuCreate(localAci, groupIdentifier, loopbackOnlyForTest)
            sfuHandle = handle
            groupId = groupIdentifier
            cachedProof = null
            joined = false
            participantCount = 0
            CommunicateRtcNative.sfuSetMuted(handle, audioMuted)
            Log.status(TAG, "connecting pure-Rust SFU group call for ${groupIdentifier.toHex()}")
            scope.launch { prepareConnectAsync(handle, groupIdentifier) }
            true
        } catch (expected: Throwable) {
            Log.status(TAG, "could not create SFU group call", expected)
            sfuHandle = 0L
            groupId = null
            false
        }
    }

    /** Join the SFU media session over HTTP v2 PUT `/v2/conference/participants` and start audio. */
    fun join() {
        val handle = sfuHandle
        val id = groupId
        if (handle <= 0L || id == null) return
        scope.launch { joinAsync(handle, id) }
    }

    /** Leave the SFU group call, stop audio & event threads, and release native resources. */
    fun leave() {
        val handle: Long
        val engine: AndroidVoiceAudioEngine?
        val proxy: TurnTlsProxy?
        val thread: Thread?
        synchronized(lock) {
            handle = sfuHandle
            sfuHandle = 0L
            groupId = null
            cachedProof = null
            joined = false
            participantCount = 0
            polling.set(false)
            engine = audioEngine
            audioEngine = null
            proxy = tlsProxy
            tlsProxy = null
            thread = eventThread
            eventThread = null
        }
        if (handle > 0L) {
            runCatching { CommunicateRtcNative.sfuLeave(handle) }
        }
        runCatching { engine?.stop() }
        runCatching { thread?.join(THREAD_JOIN_MS) }
        if (handle > 0L) {
            runCatching { CommunicateRtcNative.sfuClose(handle) }
        }
        runCatching { proxy?.close() }
        scope.coroutineContext.cancelChildren()
    }

    fun setAudioMuted(muted: Boolean) {
        audioMuted = muted
        val handle = sfuHandle
        if (handle > 0L) {
            runCatching { CommunicateRtcNative.sfuSetMuted(handle, muted) }
        }
        audioEngine?.setMuted(muted)
    }

    fun setVideoMuted(muted: Boolean, @Suppress("UNUSED_PARAMETER") isScreenShare: Boolean = false) {
        videoMuted = muted
    }

    private suspend fun prepareConnectAsync(handle: Long, id: ByteArray) {
        try {
            val members = signaling.groupMembers(id)
            if (sfuHandle == handle && members.isNotEmpty()) {
                CommunicateRtcNative.sfuSetGroupMembers(handle, members)
            }
            val proof = signaling.membershipProof(id)
            if (sfuHandle != handle || proof == null) return
            cachedProof = proof
            val req = CommunicateRtcNative.sfuBuildJoinRequest(handle, proof) ?: return
            val url = "${sfuBaseUrlForTest.trimEnd('/')}$PARTICIPANTS_PATH"
            val resp = NetworkClient.execute(
                url = url,
                method = "GET",
                headers = mapOf("Authorization" to req.authHeader),
                sslSocketFactory = sslSocketFactory(),
            )
            if (resp.status in HTTP_OK_MIN..HTTP_OK_MAX && sfuHandle == handle) {
                val peekCount = parsePeekParticipantCount(resp.bytes)
                if (peekCount != null) {
                    participantCount = peekCount
                    signaling.onGroupCallStateChanged(id, joined, peekCount)
                }
            }
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: Throwable) {
            Log.status(TAG, "SFU connect/peek preparation failed", expected)
        }
    }

    private suspend fun joinAsync(handle: Long, id: ByteArray) {
        try {
            val proof = cachedProof ?: signaling.membershipProof(id)?.also { cachedProof = it }
            if (proof == null || sfuHandle != handle) {
                Log.status(TAG, "no zkgroup membership proof; cannot join SFU group call")
                finishWithReason(handle, id, "NO_MEMBERSHIP_PROOF")
                return
            }
            val members = signaling.groupMembers(id)
            if (members.isNotEmpty() && sfuHandle == handle) {
                CommunicateRtcNative.sfuSetGroupMembers(handle, members)
            }
            val req = CommunicateRtcNative.sfuBuildJoinRequest(handle, proof)
            if (req == null || sfuHandle != handle) {
                finishWithReason(handle, id, "JOIN_BUILD_FAILED")
                return
            }
            val url = "${sfuBaseUrlForTest.trimEnd('/')}$PARTICIPANTS_PATH"
            val resp = NetworkClient.execute(
                url = url,
                method = "PUT",
                headers = mapOf(
                    "Authorization" to req.authHeader,
                    "Content-Type" to "application/json",
                ),
                body = req.bodyJson,
                sslSocketFactory = sslSocketFactory(),
            )
            if (sfuHandle != handle) return
            if (resp.status !in HTTP_OK_MIN..HTTP_OK_MAX) {
                Log.status(TAG, "SFU join HTTP ${resp.status}")
                finishWithReason(handle, id, "HTTP_${resp.status}")
                return
            }
            val proxyAddr = maybeStartTlsProxy(resp.bytes)
            val applied = CommunicateRtcNative.sfuApplyJoinResponse(handle, resp.bytes, proxyAddr)
            if (!applied) {
                finishWithReason(handle, id, "JOIN_APPLY_FAILED")
                return
            }
            startMediaAndPollLoop(handle, id)
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: Throwable) {
            Log.status(TAG, "SFU group call join failed", expected)
            finishWithReason(handle, id, "JOIN_ERROR")
        }
    }

    private fun maybeStartTlsProxy(joinJson: ByteArray): String? {
        val root = runCatching { Json.parseToJsonElement(joinJson.decodeToString()).jsonObject }.getOrNull()
            ?: return null
        val udp = root["udpAddresses"]?.jsonArray
        if (udp != null && udp.isNotEmpty()) return null
        val tls = root["tlsAddresses"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content ?: return null
        val hostname = root["hostname"]?.jsonPrimitive?.content
        val proxy = TurnTlsProxy(sslSocketFactory)
        val (_, bridged) = proxy.prepare(listOf(IceServerSpec(urls = listOf("turns:$tls"), hostname = hostname)))
        val localUrl = bridged.firstOrNull()?.url
        if (localUrl == null) {
            proxy.close()
            return null
        }
        synchronized(lock) { tlsProxy = proxy }
        return localUrl.removePrefix("turn:").substringBefore('?')
    }

    private fun startMediaAndPollLoop(handle: Long, id: ByteArray) {
        synchronized(lock) {
            if (sfuHandle != handle) return
            audioEngine = AndroidVoiceAudioEngine(appContext, handle, sfuMode = true).also {
                it.setMuted(audioMuted)
                it.start()
            }
            if (polling.compareAndSet(false, true)) {
                eventThread = Thread({ runEventLoop(handle, id) }, "signal-sfu-events").apply {
                    isDaemon = true
                    start()
                }
            }
        }
    }

    private fun runEventLoop(handle: Long, id: ByteArray) {
        while (polling.get() && sfuHandle == handle) {
            val ev = CommunicateRtcNative.sfuPollEvent(handle)
            if (ev == null) {
                runCatching { Thread.sleep(EVENT_POLL_MS) }
                continue
            }
            when (ev) {
                is CommunicateRtcNative.SfuEvent.Joined -> {
                    joined = true
                    Log.status(TAG, "SFU joined demuxId=${ev.demuxId} era=${ev.eraId}")
                    signaling.onGroupCallStateChanged(id, joined = true, participants = participantCount)
                }
                is CommunicateRtcNative.SfuEvent.ParticipantsChanged -> {
                    participantCount = ev.count
                    signaling.onGroupCallStateChanged(id, joined = joined, participants = ev.count)
                }
                is CommunicateRtcNative.SfuEvent.SpeakerChanged -> {
                    Log.debug(TAG, "SFU active speaker demuxId=${ev.demuxId}")
                }
                is CommunicateRtcNative.SfuEvent.PeerMediaKey -> {
                    Log.debug(TAG, "SFU installed E2EE key for demuxId=${ev.demuxId} gen=${ev.ratchetCounter}")
                }
                is CommunicateRtcNative.SfuEvent.Left -> {
                    finishWithReason(handle, id, ev.reason)
                    return
                }
                is CommunicateRtcNative.SfuEvent.Error -> {
                    Log.status(TAG, "SFU error: ${ev.message}")
                }
            }
        }
    }

    private fun finishWithReason(handle: Long, id: ByteArray, reason: String) {
        if (sfuHandle != handle) return
        leave()
        signaling.onGroupCallEnded(id, reason)
    }

    private fun parsePeekParticipantCount(bytes: ByteArray): Int? = runCatching {
        val obj = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        obj["participants"]?.jsonArray?.size
    }.getOrNull()

    private fun ByteArray.toHex(): String =
        take(HEX_PREFIX_BYTES).joinToString("") { "%02x".format(it) }

    companion object {
        private const val TAG = "SignalGroupCall"
        private const val SFU_URL = "https://sfu.voip.signal.org"
        private const val PARTICIPANTS_PATH = "/v2/conference/participants"
        private const val HTTP_OK_MIN = 200
        private const val HTTP_OK_MAX = 299
        private const val EVENT_POLL_MS = 20L
        private const val THREAD_JOIN_MS = 1_000L
        private const val HEX_PREFIX_BYTES = 8

        /** Create a pure-Rust `communicate_rtc` Signal Group SFU manager. */
        fun create(
            appContext: Context,
            localAci: String,
            sslSocketFactory: () -> SSLSocketFactory?,
            signaling: Signaling,
        ): SignalGroupCallManager? = try {
            WebRtcInit.ensureInitialized(appContext)
            SignalGroupCallManager(appContext, localAci, sslSocketFactory, signaling)
        } catch (expected: Throwable) {
            Log.status(TAG, "pure-Rust SFU group-call init unavailable", expected)
            null
        }
    }
}
