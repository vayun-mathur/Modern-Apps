package com.vayunmathur.books.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import com.vayunmathur.books.domain.ReaderFontFamily
import com.vayunmathur.books.domain.ReaderTheme

/** Color tokens for the EPUB reflowable reading surface. */
data class ReaderPalette(
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val secondaryText: Color,
    val blockquoteBorder: Color,
)

/** Resolves [ReaderTheme] into concrete colors, honoring [systemDark] for [ReaderTheme.SYSTEM]. */
fun resolveReaderPalette(
    theme: ReaderTheme,
    systemDark: Boolean,
): ReaderPalette {
    val effective =
        if (theme == ReaderTheme.SYSTEM) {
            if (systemDark) ReaderTheme.DARK else ReaderTheme.LIGHT
        } else {
            theme
        }
    return when (effective) {
        ReaderTheme.LIGHT, ReaderTheme.SYSTEM ->
            ReaderPalette(
                background = Color(0xFFFAFAFA),
                onBackground = Color(0xFF1A1A1A),
                surface = Color(0xFFF0F0F0),
                secondaryText = Color(0xFF5A5A5A),
                blockquoteBorder = Color(0xFFBDBDBD),
            )
        ReaderTheme.SEPIA ->
            ReaderPalette(
                background = Color(0xFFF4ECD8),
                onBackground = Color(0xFF3B2F23),
                surface = Color(0xFFEAE0C8),
                secondaryText = Color(0xFF6B5B4B),
                blockquoteBorder = Color(0xFFC4B393),
            )
        ReaderTheme.DARK ->
            ReaderPalette(
                background = Color(0xFF181A1F),
                onBackground = Color(0xFFE4E6EB),
                surface = Color(0xFF23262E),
                secondaryText = Color(0xFFA0A6B2),
                blockquoteBorder = Color(0xFF4A5060),
            )
        ReaderTheme.AMOLED ->
            ReaderPalette(
                background = Color(0xFF000000),
                onBackground = Color(0xFFDCDCDC),
                surface = Color(0xFF121212),
                secondaryText = Color(0xFF8E8E93),
                blockquoteBorder = Color(0xFF3A3A3C),
            )
    }
}

/** Maps a persisted [ReaderFontFamily] to Compose's [FontFamily]. */
fun resolveFontFamily(family: ReaderFontFamily): FontFamily =
    when (family) {
        ReaderFontFamily.SERIF -> FontFamily.Serif
        ReaderFontFamily.SANS -> FontFamily.SansSerif
        ReaderFontFamily.MONOSPACE -> FontFamily.Monospace
    }
