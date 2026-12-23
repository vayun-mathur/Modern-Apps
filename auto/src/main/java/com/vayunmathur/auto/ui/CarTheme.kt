package com.vayunmathur.auto.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme

/**
 * Coolwalk / Cielo surface and semantic color tokens for the car launcher
 * (matching Android Auto 18.3 day and night palettes).
 */
@Immutable
data class CarPalette(
    val dark: Boolean,
    val backdrop: Color,
    val cardSurface: Color,
    val cardSurfaceElevated: Color,
    val launcherSurface: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val accent: Color,
    val onAccent: Color,
    val callAnswer: Color,
    val callEnd: Color,
    val onCallAction: Color,
    val navGuidanceSurface: Color,
    val onNavGuidance: Color,
    val divider: Color,
    val progressTrack: Color,
    val progressIndicator: Color,
    val dockHighlight: Color,
    val dockActiveRing: Color,
    val badgeBackground: Color,
    val onBadge: Color,
)

/** Stock Android Auto 18.3 Coolwalk night palette (`#000000` rail/gutters, `#242627` app surface, `#222222` launcher). */
val CoolwalkDarkPalette =
    CarPalette(
        dark = true,
        backdrop = Color(0xFF000000),
        cardSurface = Color(0xFF242627),
        cardSurfaceElevated = Color(0xFF333537),
        launcherSurface = Color(0xFF222222),
        primaryText = Color(0xFFE8EAED),
        secondaryText = Color(0xFFBDC1C6),
        accent = Color(0xFF8AB4F8),
        onAccent = Color(0xFF062E6F),
        callAnswer = Color(0xFF278642),
        callEnd = Color(0xFFCA3D34),
        onCallAction = Color(0xFFFFFFFF),
        navGuidanceSurface = Color(0xFF1B6E3D),
        onNavGuidance = Color(0xFFFFFFFF),
        divider = Color(0xFF3C4043),
        progressTrack = Color(0xFF5F6368),
        progressIndicator = Color(0xFFE8EAED),
        dockHighlight = Color(0xFF282A2C),
        dockActiveRing = Color(0xFF9AA0A6),
        badgeBackground = Color(0xFF8AB4F8),
        onBadge = Color(0xFF000000),
    )

/**
 * Stock Android Auto 18.3 Coolwalk day palette: outer backdrop/gutters
 * (`#000000`), rail, App Launcher (`#222222`), and Dashboard Media Card stay
 * dark even during Day mode, while the Map/Nav card, hosted apps, and
 * call/notification surfaces switch to light (`#FFFFFF` cards, `#202124` text).
 */
val CoolwalkLightPalette =
    CarPalette(
        dark = false,
        backdrop = Color(0xFF000000),
        cardSurface = Color(0xFFFFFFFF),
        cardSurfaceElevated = Color(0xFFF1F3F4),
        launcherSurface = Color(0xFF222222),
        primaryText = Color(0xFF202124),
        secondaryText = Color(0xFF5F6368),
        accent = Color(0xFF1A73E8),
        onAccent = Color(0xFFFFFFFF),
        callAnswer = Color(0xFF278642),
        callEnd = Color(0xFFCA3D34),
        onCallAction = Color(0xFFFFFFFF),
        navGuidanceSurface = Color(0xFF1B6E3D),
        onNavGuidance = Color(0xFFFFFFFF),
        divider = Color(0xFFDADCE0),
        progressTrack = Color(0x2E000000),
        progressIndicator = Color(0xFF1A73E8),
        dockHighlight = Color(0xFF282A2C),
        dockActiveRing = Color(0xFF9AA0A6),
        badgeBackground = Color(0xFF1A73E8),
        onBadge = Color(0xFFFFFFFF),
    )

/** Active Coolwalk palette; defaults to dark for tests that compose a car card directly. */
val LocalCarPalette = staticCompositionLocalOf { CoolwalkDarkPalette }

/** Outer gutter and inter-card spacing (`coolwalk_gutter_padding = 10dp`). */
val CarGutterPadding = 10.dp

/** Dashboard and widescreen card corner radius (`coolwalk_dashboard_card_radius = 24dp`). */
val CarCardCornerRadius = 24.dp

/** Standard Coolwalk rounded `24dp` card shape. */
val CarCardShape = RoundedCornerShape(CarCardCornerRadius)

/**
 * Container shape for full-screen car routes: `RectangleShape` (0dp corners, edge-to-edge)
 * on compact `800x480` displays and [CarCardShape] (`24dp`) on widescreen displays.
 */
val LocalCarCardShape = staticCompositionLocalOf<Shape> { CarCardShape }

/** Status-bar pill corner radius (`rail_coolwalk_status_bar_corner_radius`). */
val CarStatusBarCornerRadius = 18.dp

/** Horizontal bottom rail height on compact displays (`800x480`, `y = 400..479`). */
val CarHorizontalRailHeight = 80.dp

/** Vertical driver-side rail width on widescreen displays (`cielo_vertical_rail_width`). */
val CarVerticalRailWidth = 80.dp

/** Minimum width for Coolwalk vertical rail (`SystemUi__semi_widescreen_breakpoint_dp`). */
val CarVerticalRailBreakpointDp = 880.dp

/** Minimum width/height aspect ratio for Coolwalk vertical rail (`SystemUi__widescreen_aspect_ratio_breakpoint`). */
const val CAR_VERTICAL_RAIL_ASPECT_RATIO = 1.67f

/** Dashboard primary card horizontal proportion (`dashboard_lhd_guideline_location`). */
const val CAR_DASHBOARD_WIDESCREEN_PRIMARY_WEIGHT = 0.6875f

/** Fixed right-pane width on compact `800x480` (`dashboard_driver_aligned_min_width = 304dp`, leaving 466dp map). */
val CarDashboardSecondaryCompactWidth = 304.dp

/**
 * Wraps car-display content in [DynamicTheme] (keeping `PreviewStringCapture`
 * active for metadata screenshots) and overrides Material surface/text roles
 * with the Coolwalk day or night palette.
 */
@Composable
fun CarTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) CoolwalkDarkPalette else CoolwalkLightPalette
    DynamicTheme(darkTheme = darkTheme) {
        val base = MaterialTheme.colorScheme
        val carScheme =
            base.copy(
                primary = palette.accent,
                onPrimary = palette.onAccent,
                background = palette.backdrop,
                onBackground = CoolwalkDarkPalette.primaryText,
                surface = palette.cardSurface,
                onSurface = palette.primaryText,
                surfaceVariant = palette.cardSurfaceElevated,
                onSurfaceVariant = palette.secondaryText,
                outline = palette.divider,
                outlineVariant = palette.divider,
            )
        CompositionLocalProvider(LocalCarPalette provides palette) {
            MaterialTheme(
                colorScheme = carScheme,
                content = content,
            )
        }
    }
}
