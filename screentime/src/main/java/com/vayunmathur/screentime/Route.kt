package com.vayunmathur.screentime

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

@Serializable
/** Navigation destinations for Screen Time. */
sealed interface Route : NavKey {
    @Serializable
    /** Startup loading destination shown until initial usage stats, apps, and Room rules load. */
    data object Loading : Route

    @Serializable
    /** The usage dashboard, reached from Settings > Digital Wellbeing. */
    data object Dashboard : Route

    @Serializable
    /** App limits: set a daily timer per app (MAOS only, where limits can pause apps). */
    data object Limits : Route

    @Serializable
    /** One app's usage, timer and pause state; the package name is the identity. */
    data class AppDetails(
        val packageName: String,
    ) : Route

    @Serializable
    /** The overnight wind-down schedule, reached from Settings. */
    data object WindDown : Route

    @Serializable
    /** Timer picker dialog over AppDetails for [packageName]. */
    data class AppTimerPickerDialog(
        val packageName: String,
    ) : Route
}
