package com.vayunmathur.things

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for the Things app. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination shown until persisted device pairings and state load. */
    @Serializable
    data object Loading : Route

    /** Device list and pairing destination. */
    @Serializable
    data object Devices : Route

    /** Hydration home destination. */
    @Serializable
    data object Home : Route

    /** Bottle picker dialog over [Devices], fed by the live BLE scan. */
    @Serializable
    data object BottlePickerDialog : Route

    /** Scale picker dialog over [Devices], fed by the live BLE scan. */
    @Serializable
    data object ScalePickerDialog : Route

    /** Scale-reset confirmation dialog over [Home]. */
    @Serializable
    data object ResetScaleConfirmDialog : Route
}
