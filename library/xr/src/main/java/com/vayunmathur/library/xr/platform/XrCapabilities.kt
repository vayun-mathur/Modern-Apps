package com.vayunmathur.library.xr.platform

import androidx.compose.runtime.Composable
import androidx.xr.compose.platform.LocalSpatialCapabilities
import com.vayunmathur.library.xr.domain.XrCapabilitiesSnapshot

/**
 * The only code in the fleet that touches Jetpack XR session/capability
 * APIs. Everything else consumes the pure [XrCapabilitiesSnapshot].
 *
 * Off XR (no session, phone/watch/TV) [LocalSpatialCapabilities] resolves
 * to its no-capabilities default, so [current] honestly reports all-false
 * and callers fall back to the flat UI. Capabilities can change while the
 * activity lives (Home Space vs Full Space), so this must be read in
 * composition, never cached at startup.
 */
object XrCapabilities {

    @Composable
    fun current(): XrCapabilitiesSnapshot {
        val capabilities = LocalSpatialCapabilities.current
        return XrCapabilitiesSnapshot(
            isSpatialUiEnabled = capabilities.isSpatialUiEnabled,
            isContent3dEnabled = capabilities.isContent3dEnabled,
            isAppEnvironmentEnabled = capabilities.isAppEnvironmentEnabled,
            isPassthroughControlEnabled = capabilities.isPassthroughControlEnabled,
            isSpatialAudioEnabled = capabilities.isSpatialAudioEnabled,
        )
    }
}
