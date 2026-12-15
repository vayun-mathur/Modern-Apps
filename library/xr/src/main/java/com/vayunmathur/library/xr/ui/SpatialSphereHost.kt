package com.vayunmathur.library.xr.ui

import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.xr.compose.spatial.Subspace
import androidx.xr.compose.subspace.SpatialExternalSurfaceSphere
import androidx.xr.compose.subspace.StereoMode
import com.vayunmathur.library.xr.platform.XrCapabilities

/**
 * Hosts a mono [SpatialExternalSurfaceSphere] inside a [Subspace] while 3D XR
 * content is enabled, delivering its [Surface] lifecycle to [onSurfaceCreated]
 * and [onSurfaceDestroyed]. Off XR (or in the `:library:xr-stub` phone/watch/tv
 * stand-in), this composes nothing so apps never import `androidx.xr.*`.
 */
@Composable
fun SpatialSphereHost(
    radius: Dp,
    onSurfaceCreated: (Surface) -> Unit,
    onSurfaceDestroyed: (Surface) -> Unit,
) {
    if (!XrCapabilities.current().isContent3dEnabled) return
    Subspace {
        SpatialExternalSurfaceSphere(
            stereoMode = StereoMode.Mono,
            radius = radius,
        ) {
            onSurfaceCreated(onSurfaceCreated)
            onSurfaceDestroyed(onSurfaceDestroyed)
        }
    }
}
