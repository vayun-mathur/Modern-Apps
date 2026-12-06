package com.vayunmathur.findfamily.platform

import android.content.Context
import android.os.Build
import com.vayunmathur.findfamily.domain.DeviceUwbSample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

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
 * is [UwbSessionManager.isAvailable] (SDK 36+ and FEATURE_UWB); on any pair
 * without it (including watches without UWB) finding degrades to
 * "UWB not available on this pair" and location/ring keep working.
 */
object AndroidDeviceUwbRanger : DeviceUwbRanger {
    override fun isAvailable(context: Context): Boolean = UwbSessionManager.isAvailable(context)

    override fun controllerParams(context: Context): DeviceUwbRanger.ControllerParams? {
        if (!isAvailable(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return null
        val info = UwbController(context).openController().getOrNull() ?: return null
        return DeviceUwbRanger.ControllerParams(
            localAddress = info.localAddress,
            sessionId = info.sessionId,
            sessionKey = info.sessionKey,
            channel = info.channelNumber,
            preamble = info.preambleIndex,
        )
    }

    override fun controleeAddress(context: Context): ByteArray? {
        if (!isAvailable(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return null
        return UwbController(context).openControlee().getOrNull()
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
            .map { sample ->
                DeviceUwbSample(
                    distanceMeters = sample.distanceMeters?.toDouble(),
                    azimuthDeg = sample.azimuthDeg?.toDouble(),
                    atMillis = System.currentTimeMillis(),
                )
            }
    }
}
