package com.vayunmathur.library.xr.ui

import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp

/**
 * Non-spatial stub mirroring `:library:xr`'s `SpatialSphereHost`: composes
 * nothing on phone/watch/TV form-factor builds.
 */
@Composable
fun SpatialSphereHost(
    radius: Dp,
    onSurfaceCreated: (Surface) -> Unit,
    onSurfaceDestroyed: (Surface) -> Unit,
) {
    // Non-spatial form factors have no 3D subspace.
}
