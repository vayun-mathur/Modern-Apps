package com.vayunmathur.books.ui.dialogs

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.ReaderFontFamily
import com.vayunmathur.books.domain.ReaderSettings
import com.vayunmathur.books.domain.ReaderTheme
import com.vayunmathur.books.ui.resolveFontFamily
import com.vayunmathur.books.ui.resolveReaderPalette
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import java.util.Locale
import kotlin.math.roundToInt

/** Dialog for adjusting EPUB reader theme, font family, font size, line height, and margins. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EpubSettingsDialog(
    settings: ReaderSettings,
    onUpdateSettings: ((ReaderSettings) -> ReaderSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val previewPalette = resolveReaderPalette(settings.theme, isSystemInDarkTheme())
    val previewFont = resolveFontFamily(settings.fontFamily)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.epub_settings_title)) },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_theme_label),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ReaderTheme.entries.forEach { theme ->
                        FilterChip(
                            selected = settings.theme == theme,
                            onClick = { onUpdateSettings { it.copy(theme = theme) } },
                            label = { Text(themeLabel(theme)) },
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.settings_font_label),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ReaderFontFamily.entries.forEach { family ->
                        FilterChip(
                            selected = settings.fontFamily == family,
                            onClick = { onUpdateSettings { it.copy(fontFamily = family) } },
                            label = { Text(fontLabel(family)) },
                        )
                    }
                }

                SliderSection(
                    label = stringResource(R.string.settings_font_size, settings.fontSizeSp.roundToInt()),
                    value = settings.fontSizeSp,
                    range = ReaderSettings.MIN_FONT_SIZE_SP..ReaderSettings.MAX_FONT_SIZE_SP,
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(fontSizeSp = value.roundToInt().toFloat()) }
                    },
                )

                val lineHeightText = String.format(Locale.US, "%.1f", settings.lineHeightMultiplier)
                SliderSection(
                    label = stringResource(R.string.settings_line_height, lineHeightText),
                    value = settings.lineHeightMultiplier,
                    range = ReaderSettings.MIN_LINE_HEIGHT..ReaderSettings.MAX_LINE_HEIGHT,
                    onValueChange = { value ->
                        val rounded = (value * 10f).roundToInt() / 10f
                        onUpdateSettings { it.copy(lineHeightMultiplier = rounded) }
                    },
                )

                SliderSection(
                    label = stringResource(R.string.settings_margins, settings.marginHorizontalDp),
                    value = settings.marginHorizontalDp.toFloat(),
                    range = ReaderSettings.MIN_MARGIN_DP.toFloat()..ReaderSettings.MAX_MARGIN_DP.toFloat(),
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(marginHorizontalDp = value.roundToInt()) }
                    },
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = previewPalette.background,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.settings_preview_sample),
                        color = previewPalette.onBackground,
                        fontFamily = previewFont,
                        fontSize = settings.fontSizeSp.sp,
                        lineHeight = (settings.fontSizeSp * settings.lineHeightMultiplier).sp,
                        modifier =
                            Modifier.padding(
                                horizontal = (settings.marginHorizontalDp / 2).coerceAtLeast(8).dp,
                                vertical = 10.dp,
                            ),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.done))
            }
        },
    )
}

@Composable
private fun SliderSection(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Slider(value = value, onValueChange = onValueChange, valueRange = range)
    }
}

@Composable
private fun themeLabel(theme: ReaderTheme): String =
    stringResource(
        when (theme) {
            ReaderTheme.SYSTEM -> R.string.theme_system
            ReaderTheme.LIGHT -> R.string.theme_light
            ReaderTheme.SEPIA -> R.string.theme_sepia
            ReaderTheme.DARK -> R.string.theme_dark
            ReaderTheme.AMOLED -> R.string.theme_amoled
        },
    )

@Composable
private fun fontLabel(family: ReaderFontFamily): String =
    stringResource(
        when (family) {
            ReaderFontFamily.SERIF -> R.string.font_serif
            ReaderFontFamily.SANS -> R.string.font_sans
            ReaderFontFamily.MONOSPACE -> R.string.font_mono
        },
    )
