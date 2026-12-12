package com.vayunmathur.library.xr.platform

import androidx.compose.runtime.Composable
import com.vayunmathur.library.xr.domain.XrCapabilitiesSnapshot

/**
 * Non-spatial stub: this build carries no XR runtime, so capabilities are
 * always [XrCapabilitiesSnapshot.None] and callers render their flat UI.
 */
object XrCapabilities {

    @Composable
    fun current(): XrCapabilitiesSnapshot = XrCapabilitiesSnapshot.None
}
