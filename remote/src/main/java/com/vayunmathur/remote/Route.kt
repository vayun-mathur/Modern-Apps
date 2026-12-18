package com.vayunmathur.remote

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for `:remote`. */
@Serializable
sealed interface Route : NavKey {
    @Serializable
    data object Loading : Route

    @Serializable
    data object DeviceList : Route

    @Serializable
    data class Remote(
        val deviceId: String,
    ) : Route

    @Serializable
    data class PairDialog(
        val host: String,
        val port: Int,
        val name: String,
    ) : Route

    @Serializable
    data object ManualAddDialog : Route

    @Serializable
    data class KeyboardDialog(
        val deviceId: String,
    ) : Route

    @Serializable
    data class AppsDialog(
        val deviceId: String,
    ) : Route

    @Serializable
    data class ForgetDeviceDialog(
        val deviceId: String,
    ) : Route
}
