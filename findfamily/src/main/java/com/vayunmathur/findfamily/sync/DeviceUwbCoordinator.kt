package com.vayunmathur.findfamily.sync

import android.content.Context
import com.vayunmathur.findfamily.domain.DeviceUwbSample
import com.vayunmathur.findfamily.platform.AndroidDeviceUwbRanger
import com.vayunmathur.findfamily.platform.DeviceUwbRanger
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbKind
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbMessage
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
    var ranger: DeviceUwbRanger = AndroidDeviceUwbRanger
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var rangingJob: Job? = null
    private var pendingController: DeviceUwbRanger.ControllerParams? = null

    private val _samples = MutableStateFlow<List<DeviceUwbSample>>(emptyList())
    val samples: StateFlow<List<DeviceUwbSample>> = _samples.asStateFlow()

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    fun isAvailable(context: Context): Boolean = ranger.isAvailable(context)

    /** Start finding the paired device: become controller and send the session params. */
    suspend fun startFinding(context: Context, send: suspend (WearDeviceUwbMessage) -> Boolean): Boolean {
        val params = ranger.controllerParams(context) ?: return false
        pendingController = params
        _samples.value = emptyList()
        return send(
            WearDeviceUwbMessage(
                kind = WearDeviceUwbKind.FIND_REQUEST,
                sessionId = params.sessionId,
                channel = params.channel,
                preamble = params.preamble,
                sessionKeyB64 = Base64.encode(params.sessionKey),
                localAddressB64 = Base64.encode(params.localAddress),
                requestedAtMillis = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun stopFinding(send: suspend (WearDeviceUwbMessage) -> Boolean) {
        send(WearDeviceUwbMessage(kind = WearDeviceUwbKind.FIND_STOP, requestedAtMillis = System.currentTimeMillis()))
        stopLocal()
    }

    fun stopLocal() {
        rangingJob?.cancel()
        rangingJob = null
        pendingController = null
        _active.value = false
    }

    /** Handle one conduit UWB message on either side. */
    fun handleMessage(context: Context, message: WearDeviceUwbMessage, send: suspend (WearDeviceUwbMessage) -> Boolean) {
        when (message.kind) {
            WearDeviceUwbKind.FIND_STOP -> stopLocal()
            WearDeviceUwbKind.FIND_REQUEST -> {
                val address = ranger.controleeAddress(context) ?: return
                scope.launch {
                    send(
                        WearDeviceUwbMessage(
                            kind = WearDeviceUwbKind.FIND_ACCEPT,
                            sessionId = message.sessionId,
                            channel = message.channel,
                            preamble = message.preamble,
                            sessionKeyB64 = message.sessionKeyB64,
                            localAddressB64 = Base64.encode(address),
                            requestedAtMillis = System.currentTimeMillis(),
                        ),
                    )
                    val peer = runCatching { Base64.decode(message.localAddressB64) }.getOrNull() ?: return@launch
                    val key = runCatching { Base64.decode(message.sessionKeyB64) }.getOrNull() ?: return@launch
                    startRanging(context, DeviceUwbRanger.Role.Controlee, address, peer, message.sessionId, key, message.channel, message.preamble)
                }
            }
            WearDeviceUwbKind.FIND_ACCEPT -> {
                val params = pendingController ?: return
                val peer = runCatching { Base64.decode(message.localAddressB64) }.getOrNull() ?: return
                startRanging(context, DeviceUwbRanger.Role.Controller, params.localAddress, peer, params.sessionId, params.sessionKey, params.channel, params.preamble)
            }
        }
    }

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
        rangingJob?.cancel()
        _active.value = true
        rangingJob = scope.launch {
            ranger.range(context.applicationContext, role, local, peer, sessionId, key, channel, preamble)
                .collect { sample -> _samples.value = (_samples.value + sample).takeLast(20) }
        }
    }
}
