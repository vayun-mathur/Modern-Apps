package com.vayunmathur.library.xr.domain

/**
 * Pure snapshot of the Jetpack XR spatial capabilities, decoupled from the
 * Compose runtime so the capability-to-layout decision can be unit-tested
 * on the JVM without an XR session. The all-false value is the honest
 * fallback on every non-XR device (and on XR devices before a session
 * exists): the app must render its normal flat UI.
 */
data class XrCapabilitiesSnapshot(
    val isSpatialUiEnabled: Boolean = false,
    val isContent3dEnabled: Boolean = false,
    val isAppEnvironmentEnabled: Boolean = false,
    val isPassthroughControlEnabled: Boolean = false,
    val isSpatialAudioEnabled: Boolean = false,
) {
    companion object {
        /** No spatial capability: the fallback on phones, watches and TVs. */
        val None = XrCapabilitiesSnapshot()
    }
}

/** How the root content should be hosted. */
enum class XrLayoutMode {
    /** Render content directly, exactly as the flat app does today. */
    FLAT,

    /** Host content in a single spatial panel inside a Subspace. */
    SPATIAL_PANEL,
}

/**
 * The one capability-to-layout decision every app shares. Only spatial UI
 * gates the panel: 3D content, environments, passthrough and spatial audio
 * are per-feature extras layered on later, never a reason on their own to
 * move the app's 2D UI into a panel.
 */
fun decideLayout(capabilities: XrCapabilitiesSnapshot): XrLayoutMode =
    if (capabilities.isSpatialUiEnabled) XrLayoutMode.SPATIAL_PANEL else XrLayoutMode.FLAT

/** Default main-panel width in dp (Google's comfortable reading panel). */
const val MAIN_PANEL_WIDTH_DP: Int = 1488

/** Default main-panel height in dp. */
const val MAIN_PANEL_HEIGHT_DP: Int = 1056
