package com.vayunmathur.communicate.ui.call

import androidx.compose.runtime.Composable
import com.vayunmathur.communicate.data.call.InAppCallVideoController

/** Release-variant no-op: release has no video lines and zero `org.webrtc.*` dependency. */
@Composable
internal fun LegacyCallVideoFallback(
    controller: InAppCallVideoController,
    showRemote: Boolean,
    showLocal: Boolean,
) = Unit
