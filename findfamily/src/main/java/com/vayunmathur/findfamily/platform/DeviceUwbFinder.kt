package com.vayunmathur.findfamily.platform

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.vayunmathur.findfamily.domain.DeviceUwbSample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion

/** Capability + ranging seam for own-device UWB finding, so UI/state logic is testable with a fake. */
interface DeviceUwbRanger {
    fun isAvailable(context: Context): Boolean
    fun controllerParams(context: Context): ControllerParams?
    fun controleeAddress(context: Context): ByteArray?
    fun range(
        context: Context,
        role: Role,
        localAddress: ByteArray,
        peerAddress: ByteArray,
        sessionId: Int,
        sessionKey: ByteArray,
        channel: Int,
        preamble: Int,
    ): Flow<DeviceUwbSample>

    enum class Role { Controller, Controlee }

    data class ControllerParams(
        val localAddress: ByteArray,
        val sessionId: Int,
        val sessionKey: ByteArray,
        val channel: Int,
        val preamble: Int,
    )
}

/**
 * Android ranger over the existing API-36 [UwbController] stack. Availability
 * requires both [UwbSessionManager.isAvailable] (SDK 36+ and FEATURE_UWB) and
 * the runtime `android.permission.RANGING` grant; on any pair without it
 * (including watches without UWB) finding degrades to
 * "UWB not available on this pair" and location/ring keep working.
 */
object AndroidDeviceUwbRanger : DeviceUwbRanger {
    const val RANGING_PERMISSION = "android.permission.RANGING"

    fun hasRangingPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, RANGING_PERMISSION) == PackageManager.PERMISSION_GRANTED

    override fun isAvailable(context: Context): Boolean =
        UwbSessionManager.isAvailable(context) && hasRangingPermission(context)

    override fun controllerParams(context: Context): DeviceUwbRanger.ControllerParams? {
        if (!isAvailable(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return null
        val ctrl = UwbController(context)
        return try {
            val info = ctrl.openController().getOrNull() ?: return null
            DeviceUwbRanger.ControllerParams(
                localAddress = info.localAddress,
                sessionId = info.sessionId,
                sessionKey = info.sessionKey,
                channel = info.channelNumber,
                preamble = info.preambleIndex,
            )
        } finally {
            ctrl.stop()
        }
    }

    override fun controleeAddress(context: Context): ByteArray? {
        if (!hasRangingPermission(context) || !isAvailable(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) {
            return null
        }
        val ctrl = UwbController(context)
        return try {
            ctrl.openControlee().getOrNull()
        } finally {
            ctrl.stop()
        }
    }

    override fun range(
        context: Context,
        role: DeviceUwbRanger.Role,
        localAddress: ByteArray,
        peerAddress: ByteArray,
        sessionId: Int,
        sessionKey: ByteArray,
        channel: Int,
        preamble: Int,
    ): Flow<DeviceUwbSample> {
        if (!isAvailable(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return emptyFlow()
        val controller = UwbController(context)
        val uwbRole = if (role == DeviceUwbRanger.Role.Controller) {
            UwbController.Role.Initiator
        } else {
            UwbController.Role.Responder
        }
        return controller.stream(uwbRole, localAddress, peerAddress, sessionId, sessionKey, channel, preamble)
            .onCompletion { controller.stop() }
            .map { sample ->
                DeviceUwbSample(
                    distanceMeters = sample.distanceMeters?.toDouble(),
                    azimuthDeg = sample.azimuthDeg?.toDouble(),
                    atMillis = System.currentTimeMillis(),
                    peerDisconnected = sample.peerDisconnected,
                )
            }
    }
}
