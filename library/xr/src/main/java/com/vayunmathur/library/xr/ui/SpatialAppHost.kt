package com.vayunmathur.library.xr.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.xr.compose.spatial.Subspace
import androidx.xr.compose.subspace.SpatialPanel
import androidx.xr.compose.subspace.layout.SubspaceModifier
import androidx.xr.compose.subspace.layout.size
import com.vayunmathur.library.xr.domain.MAIN_PANEL_HEIGHT_DP
import com.vayunmathur.library.xr.domain.MAIN_PANEL_WIDTH_DP
import com.vayunmathur.library.xr.domain.XrLayoutMode
import com.vayunmathur.library.xr.domain.decideLayout
import com.vayunmathur.library.xr.platform.XrCapabilities

/**
 * The one composable every app wraps its root content in. When spatial UI
 * is available the content is hosted in a single [SpatialPanel] inside a
 * [Subspace]; otherwise the content renders directly, untouched, so the
 * flat phone/watch/TV path is structurally identical to today.
 *
 * Wave 0 spike scope: one main panel, no Orbiters, no multi-panel split.
 * Wave 1 hardens panel sizing, Orbiter placement and detail hosts.
 */
@Composable
fun SpatialAppHost(content: @Composable () -> Unit) {
    when (decideLayout(XrCapabilities.current())) {
        XrLayoutMode.SPATIAL_PANEL -> {
            Subspace {
                SpatialPanel(
                    modifier = SubspaceModifier.size(
                        width = MAIN_PANEL_WIDTH_DP.dp,
                        height = MAIN_PANEL_HEIGHT_DP.dp,
                    ),
                ) {
                    content()
                }
            }
        }
        XrLayoutMode.FLAT -> content()
    }
}
