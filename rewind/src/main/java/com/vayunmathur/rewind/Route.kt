package com.vayunmathur.rewind

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface Route : NavKey {
    @Serializable data object Loading : Route
    @Serializable data object Journal : Route
    @Serializable data class Day(val epochDay: Long) : Route
    @Serializable data object WatchLogs : Route
}
