package com.vayunmathur.findfamily.sync

import android.content.Context
import com.vayunmathur.findfamily.domain.DeviceUwbSample
import com.vayunmathur.findfamily.platform.AndroidDeviceUwbRanger
import com.vayunmathur.findfamily.platform.DeviceUwbRanger
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbKind
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbMessage
import com.vayunmathur.library.wearlink.findfamily.validateWearDeviceUwbMessage
import com.vayunmathur.library.wearlink.findfamily.wearUwbIsFresh
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Coordinates an own-device UWB find session over the conduit: session
 * params/address exchange as conduit messages, ranging locally via
 * [DeviceUwbRanger]. No backend involvement. Either side can be controller
 * (finder) or controlee (found device), so phone->watch and watch->phone
 * finding are symmetric.
 */
object DeviceUwbCoordinator {
    private const val TAG = "DeviceUwbCoordinator"
    const val CONTROLEE_INACTIVITY_TIMEOUT_MS = 60_000L

    var ranger: DeviceUwbRanger = AndroidDeviceUwbRanger
    internal var clock: () -> Long = { System.currentTimeMillis() }
    internal var controleeTimeoutMs: Long = CONTROLEE_INACTIVITY_TIMEOUT_MS

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var rangingJob: Job? = null
    private var pendingController: DeviceUwbRanger.ControllerParams? = null
    private var activeSessionId: Int? = null

    private val _samples = MutableStateFlow<List<DeviceUwbSample>>(emptyList())
    val samples: StateFlow<List<DeviceUwbSample>> = _samples.asStateFlow()

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun isAvailable(context: Context): Boolean = ranger.isAvailable(context)

    fun hasActiveSession(): Boolean = synchronized(lock) {
        _active.value || pendingController != null
    }

    /** Start finding the paired device: become controller and send the session params. */
    suspend fun startFinding(context: Context, send: suspend (WearDeviceUwbMessage) -> Boolean): Boolean {
        val params = ranger.controllerParams(context) ?: return false
        synchronized(lock) {
            rangingJob?.cancel()
            rangingJob = null
            pendingController = params
            activeSessionId = params.sessionId
            _samples.value = emptyList()
            _error.value = null
            _active.value = true
        }
        val sent = try {
            send(
                WearDeviceUwbMessage(
                    kind = WearDeviceUwbKind.FIND_REQUEST,
                    sessionId = params.sessionId,
                    channel = params.channel,
                    preamble = params.preamble,
                    sessionKeyB64 = Base64.encode(params.sessionKey),
                    localAddressB64 = Base64.encode(params.localAddress),
                    requestedAtMillis = clock(),
                ),
            )
        } catch (e: CancellationException) {
            synchronized(lock) {
                if (pendingController === params) {
                    pendingController = null
                    activeSessionId = null
                    _active.value = false
                }
            }
            throw e
        } catch (_: Exception) {
            false
        }
        if (!sent) {
            synchronized(lock) {
                if (pendingController === params) {
                    pendingController = null
                    activeSessionId = null
                    _active.value = false
                }
            }
        }
        return sent
    }

    suspend fun stopFinding(send: suspend (WearDeviceUwbMessage) -> Boolean) {
        val sessionId = synchronized(lock) { activeSessionId ?: pendingController?.sessionId ?: 0 }
        stopLocal()
        try {
            send(
                WearDeviceUwbMessage(
                    kind = WearDeviceUwbKind.FIND_STOP,
                    sessionId = sessionId,
                    requestedAtMillis = clock(),
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "stopFinding send failed", e)
        }
    }

    fun stopLocal() {
        synchronized(lock) {
            rangingJob?.cancel()
            rangingJob = null
            pendingController = null
            activeSessionId = null
            _active.value = false
            _error.value = null
        }
    }

    /** Handle one conduit UWB message on either side. */
    fun handleMessage(context: Context, message: WearDeviceUwbMessage, send: suspend (WearDeviceUwbMessage) -> Boolean) {
        val now = clock()
        when (message.kind) {
            WearDeviceUwbKind.FIND_STOP -> {
                if (message.requestedAtMillis > 0L && !wearUwbIsFresh(message, now)) return
                val shouldStop = synchronized(lock) {
                    val current = activeSessionId ?: pendingController?.sessionId
                    message.sessionId == 0 || current == null || message.sessionId == current
                }
                if (shouldStop) stopLocal()
            }
            WearDeviceUwbKind.FIND_REQUEST -> {
                if (!wearUwbIsFresh(message, now)) return
                if (!validateWearDeviceUwbMessage(message)) return
                // Validate/decode base64 params BEFORE acquiring controlee address or sending FIND_ACCEPT.
                val peer = runCatching { Base64.decode(message.localAddressB64) }.getOrNull() ?: return
                val key = runCatching { Base64.decode(message.sessionKeyB64) }.getOrNull() ?: return
                val address = ranger.controleeAddress(context) ?: return
                val appContext = context.applicationContext
                synchronized(lock) {
                    rangingJob?.cancel()
                    rangingJob = null
                    pendingController = null
                    activeSessionId = message.sessionId
                }
                scope.launch {
                    val accepted = try {
                        send(
                            WearDeviceUwbMessage(
                                kind = WearDeviceUwbKind.FIND_ACCEPT,
                                sessionId = message.sessionId,
                                channel = message.channel,
                                preamble = message.preamble,
                                sessionKeyB64 = message.sessionKeyB64,
                                localAddressB64 = Base64.encode(address),
                                requestedAtMillis = clock(),
                            ),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    val stillMatches = synchronized(lock) { activeSessionId == message.sessionId }
                    if (!accepted || !stillMatches) {
                        synchronized(lock) {
                            if (activeSessionId == message.sessionId) activeSessionId = null
                        }
                        return@launch
                    }
                    startRanging(
                        appContext,
                        DeviceUwbRanger.Role.Controlee,
                        address,
                        peer,
                        message.sessionId,
                        key,
                        message.channel,
                        message.preamble,
                    )
                }
            }
            WearDeviceUwbKind.FIND_ACCEPT -> {
                if (!wearUwbIsFresh(message, now)) return
                if (!validateWearDeviceUwbMessage(message)) return
                val peer = runCatching { Base64.decode(message.localAddressB64) }.getOrNull() ?: return
                val params = synchronized(lock) {
                    val pending = pendingController ?: return
                    if (message.sessionId != pending.sessionId) return
                    pendingController = null
                    activeSessionId = pending.sessionId
                    pending
                }
                startRanging(
                    context,
                    DeviceUwbRanger.Role.Controller,
                    params.localAddress,
                    peer,
                    params.sessionId,
                    params.sessionKey,
                    params.channel,
                    params.preamble,
                )
            }
        }
    }

    // Broad catch is deliberate: android.ranging / UWB radio errors surface as runtime exceptions
    // and must transition the UI to an unavailable/error state rather than crashing Dispatchers.IO.
    @Suppress("TooGenericExceptionCaught")
    private fun startRanging(
        context: Context,
        role: DeviceUwbRanger.Role,
        local: ByteArray,
        peer: ByteArray,
        sessionId: Int,
        key: ByteArray,
        channel: Int,
        preamble: Int,
    ) {
        val appContext = context.applicationContext
        synchronized(lock) {
            rangingJob?.cancel()
            _error.value = null
            _active.value = true
            activeSessionId = sessionId
            rangingJob = scope.launch {
                var timeoutJob: Job? = null
                fun armControleeTimeout() {
                    if (role != DeviceUwbRanger.Role.Controlee) return
                    timeoutJob?.cancel()
                    timeoutJob = launch {
                        delay(controleeTimeoutMs)
                        Log.status(TAG, "controlee UWB session timed out after ${controleeTimeoutMs}ms inactivity")
                        stopLocal()
                    }
                }
                try {
                    armControleeTimeout()
                    ranger.range(appContext, role, local, peer, sessionId, key, channel, preamble)
                        .collect { sample ->
                            if (!sample.peerDisconnected) armControleeTimeout()
                            _samples.value = (_samples.value + sample).takeLast(20)
                        }
                    synchronized(lock) {
                        if (activeSessionId == sessionId) {
                            _active.value = false
                            activeSessionId = null
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG, "own-device UWB ranging failed", e)
                    synchronized(lock) {
                        if (activeSessionId == sessionId) {
                            _error.value = e.message ?: "UWB ranging failed"
                            _active.value = false
                            activeSessionId = null
                        }
                    }
                } finally {
                    timeoutJob?.cancel()
                }
            }
        }
    }
}
