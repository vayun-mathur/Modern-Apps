package com.vayunmathur.library.carhost

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.ui.MaterialTheme

/**
 * Stock Android Auto 18.3 Material template palette and geometry tokens
 * (derived from live 800x480 screenshots and `material_*` / `template_*` dimens).
 */
@Immutable
internal data class CarTemplatePalette(
    val dark: Boolean,
    val surface: Color,
    val surfaceElevated: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val divider: Color,
    val chipBorder: Color,
    val accent: Color,
    val onAccent: Color,
    val tabIndicator: Color,
    val scrollbarThumb: Color,
    val navGuidanceSurface: Color,
    val onNavGuidance: Color,
    val routeSelectedSurface: Color,
)

internal val CarTemplateDarkPalette =
    CarTemplatePalette(
        dark = true,
        surface = Color(0xFF242627),
        surfaceElevated = Color(0xFF333537),
        primaryText = Color(0xFFE8EAED),
        secondaryText = Color(0xFFBDC1C6),
        divider = Color(0xFF3C4043),
        chipBorder = Color(0xFF8E918F),
        accent = Color(0xFF8AB4F8),
        onAccent = Color(0xFF062E6F),
        tabIndicator = Color(0xFF3C484B),
        scrollbarThumb = Color(0xFF6B6E70),
        navGuidanceSurface = Color(0xFF1B6E3D),
        onNavGuidance = Color(0xFFFFFFFF),
        routeSelectedSurface = Color(0xFF2A3B52),
    )

internal val CarTemplateLightPalette =
    CarTemplatePalette(
        dark = false,
        surface = Color(0xFFFFFFFF),
        surfaceElevated = Color(0xFFF1F3F4),
        primaryText = Color(0xFF202124),
        secondaryText = Color(0xFF5F6368),
        divider = Color(0xFFDADCE0),
        chipBorder = Color(0xFF747775),
        accent = Color(0xFF1A73E8),
        onAccent = Color(0xFFFFFFFF),
        tabIndicator = Color(0xFFD3E3FD),
        scrollbarThumb = Color(0xFF9AA0A6),
        navGuidanceSurface = Color(0xFF1B6E3D),
        onNavGuidance = Color(0xFFFFFFFF),
        routeSelectedSurface = Color(0xFFE8F0FE),
    )

/** Resolves the stock Android Auto 18.3 template palette matching the host theme polarity. */
@Composable
internal fun rememberCarTemplatePalette(): CarTemplatePalette {
    val dark = MaterialTheme.colorScheme.surface.luminance() < DARK_LUMINANCE_THRESHOLD
    return if (dark) CarTemplateDarkPalette else CarTemplateLightPalette
}

internal object CarTemplateDimens {
    val HeaderHeight = 76.dp
    val TabHeaderHeight = 88.dp
    val HorizontalPadding = 24.dp
    val ScrollbarLaneEndPadding = 32.dp
    val RowMinHeight = 76.dp
    val RowVerticalPadding = 14.dp
    val RowLargeImageSize = 56.dp
    val RowSmallImageSize = 36.dp
    val HeaderAppIconSize = 44.dp
    val HeaderBackTouchTarget = 60.dp
    val HeaderBackIconSize = 28.dp
    val ActionPillHeight = 58.dp
    val ActionPillMinWidth = 136.dp
    val HeaderActionHeight = 52.dp
    val ChipMinHeight = 54.dp
    val TabIndicatorWidth = 72.dp
    val TabIndicatorHeight = 40.dp
    val TabIconSize = 28.dp
    val GridTileImageSize = 84.dp
    val CardCornerRadius = 20.dp
    val ImageCornerRadius = 12.dp
    val ChipCornerRadius = 8.dp
    val Gap = 12.dp

    val HeaderTitleSize = 26.sp
    val HeaderTitleLineHeight = 32.sp
    val SectionHeaderSize = 20.sp
    val RowTitleSize = 24.sp
    val RowTitleLineHeight = 30.sp
    val RowSubtitleSize = 19.sp
    val RowSubtitleLineHeight = 25.sp
    val ChipTextSize = 20.sp
    val ActionTextSize = 19.sp
    val TabLabelSize = 17.sp
    val GridTitleSize = 18.sp
    val GridSubtitleSize = 15.sp

    val CardShape = RoundedCornerShape(CardCornerRadius)
    val ImageShape = RoundedCornerShape(ImageCornerRadius)
    val ChipShape = RoundedCornerShape(ChipCornerRadius)
    val PillShape = RoundedCornerShape(percent = 50)
}

private const val DARK_LUMINANCE_THRESHOLD = 0.5f
