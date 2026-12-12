package com.vayunmathur.library.xr.ui

import androidx.compose.runtime.Composable

/**
 * Non-spatial stub: renders [content] directly, exactly as the flat
 * phone/watch path of the real `SpatialAppHost` does off XR.
 */
@Composable
fun SpatialAppHost(content: @Composable () -> Unit) {
    content()
}
