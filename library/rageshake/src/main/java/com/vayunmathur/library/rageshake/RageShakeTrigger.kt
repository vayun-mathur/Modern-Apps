package com.vayunmathur.library.rageshake

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * In-process trigger channel so shared UI surfaces (Settings, TV/XR menus,
 * post-crash snackbar actions) can open [RageShakeHost]'s report dialog
 * without requiring an accelerometer shake.
 */
object RageShakeTrigger {
    private val _requests =
        MutableSharedFlow<RageShakeCategory?>(
            replay = 0,
            extraBufferCapacity = 4,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    val requests: SharedFlow<RageShakeCategory?> = _requests.asSharedFlow()

    /** Request the active [RageShakeHost] to capture screen context and open the report dialog. */
    fun request(initialCategory: RageShakeCategory? = null) {
        _requests.tryEmit(initialCategory)
    }
}
