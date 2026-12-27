package com.vayunmathur.photos.ui

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.photos.R
import com.vayunmathur.photos.data.ImageAdjustments
import com.vayunmathur.photos.data.toColorMatrix
import com.vayunmathur.photos.data.toImageAdjustments
import com.vayunmathur.photos.domain.SimplePhotoEditState
import com.vayunmathur.photos.domain.SimplePhotoFilterPreset
import com.vayunmathur.photos.domain.SimplePhotoSlider
import kotlin.math.roundToInt

/**
 * Single-surface bottom (or side) control bar for Simple Photo Edit mode:
 * horizontal filter preset strip + compact core-slider pills + live slider.
 * Zero submenus or nested tabs.
 */
@Composable
internal fun SimpleEditPhotoControls(
    state: SimplePhotoEditState,
    selectedSlider: SimplePhotoSlider,
    baseBitmap: Bitmap?,
    onSelectFilter: (SimplePhotoFilterPreset) -> Unit,
    onSelectSlider: (SimplePhotoSlider) -> Unit,
    onSliderChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    sidePanel: Boolean = false,
    topPaddingDp: Dp = 0.dp,
    bottomPaddingDp: Dp = 0.dp,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = bottomPaddingDp)
                .then(
                    if (sidePanel) {
                        Modifier.padding(top = topPaddingDp).verticalScroll(rememberScrollState())
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SimpleFilterStrip(
                baseBitmap = baseBitmap,
                selectedPreset = state.preset,
                onSelectFilter = onSelectFilter,
            )
            SimpleSliderSection(
                state = state,
                selectedSlider = selectedSlider,
                onSelectSlider = onSelectSlider,
                onSliderChange = onSliderChange,
            )
        }
    }
}

@Composable
private fun SimpleFilterStrip(
    baseBitmap: Bitmap?,
    selectedPreset: SimplePhotoFilterPreset,
    onSelectFilter: (SimplePhotoFilterPreset) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SimplePhotoFilterPreset.entries.forEach { preset ->
            val selected = preset == selectedPreset
            val label = stringResource(preset.labelRes())
            Column(
                modifier = Modifier
                    .width(64.dp)
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = selected,
                        role = Role.Button,
                        onClick = { onSelectFilter(preset) },
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val shape = RoundedCornerShape(10.dp)
                val borderMod = if (selected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                }
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(shape)
                        .then(borderMod),
                ) {
                    if (baseBitmap != null) {
                        val adjustments = remember(preset) { preset.toImageAdjustments() }
                        val colorFilter = remember(adjustments) {
                            if (adjustments == ImageAdjustments()) {
                                null
                            } else {
                                ColorFilter.colorMatrix(ColorMatrix(adjustments.toColorMatrix().array))
                            }
                        }
                        Image(
                            bitmap = baseBitmap.asImageBitmap(),
                            contentDescription = label,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            colorFilter = colorFilter,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(presetSwatchBrush(preset)),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = label,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun SimpleSliderSection(
    state: SimplePhotoEditState,
    selectedSlider: SimplePhotoSlider,
    onSelectSlider: (SimplePhotoSlider) -> Unit,
    onSliderChange: (Float) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SimplePhotoSlider.entries.forEach { slider ->
                val value = state.sliderValue(slider).roundToInt()
                val baseLabel = stringResource(slider.labelRes())
                val pillLabel = if (value != 0) "$baseLabel $value" else baseLabel
                SelectableChip(
                    label = pillLabel,
                    selected = slider == selectedSlider,
                    onClick = { onSelectSlider(slider) },
                    cornerRadius = 16.dp,
                    horizontalPadding = 12.dp,
                )
            }
        }
        val activeValue = state.sliderValue(selectedSlider)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Slider(
                value = activeValue,
                onValueChange = onSliderChange,
                valueRange = SimplePhotoEditState.SLIDER_MIN..SimplePhotoEditState.SLIDER_MAX,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = activeValue.roundToInt().toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(34.dp),
                textAlign = TextAlign.End,
            )
        }
    }
}

@StringRes
internal fun SimplePhotoFilterPreset.labelRes(): Int = when (this) {
    SimplePhotoFilterPreset.Original -> R.string.simple_filter_original
    SimplePhotoFilterPreset.Vivid -> R.string.simple_filter_vivid
    SimplePhotoFilterPreset.Warm -> R.string.simple_filter_warm
    SimplePhotoFilterPreset.Cool -> R.string.simple_filter_cool
    SimplePhotoFilterPreset.BW -> R.string.simple_filter_bw
    SimplePhotoFilterPreset.Film -> R.string.simple_filter_film
    SimplePhotoFilterPreset.Matte -> R.string.simple_filter_matte
    SimplePhotoFilterPreset.Dramatic -> R.string.simple_filter_dramatic
}

@StringRes
internal fun SimplePhotoSlider.labelRes(): Int = when (this) {
    SimplePhotoSlider.Brightness -> R.string.adj_brightness
    SimplePhotoSlider.Contrast -> R.string.adj_contrast
    SimplePhotoSlider.Saturation -> R.string.adj_saturation
    SimplePhotoSlider.Warmth -> R.string.adj_warmth
}

private fun presetSwatchBrush(preset: SimplePhotoFilterPreset): Brush = when (preset) {
    SimplePhotoFilterPreset.Original -> Brush.linearGradient(listOf(Color(0xFF607D8B), Color(0xFF90A4AE)))
    SimplePhotoFilterPreset.Vivid -> Brush.linearGradient(listOf(Color(0xFFFF7043), Color(0xFF29B6F6)))
    SimplePhotoFilterPreset.Warm -> Brush.linearGradient(listOf(Color(0xFFFF8F00), Color(0xFFFFD54F)))
    SimplePhotoFilterPreset.Cool -> Brush.linearGradient(listOf(Color(0xFF0288D1), Color(0xFF80DEEA)))
    SimplePhotoFilterPreset.BW -> Brush.linearGradient(listOf(Color(0xFF212121), Color(0xFFBDBDBD)))
    SimplePhotoFilterPreset.Film -> Brush.linearGradient(listOf(Color(0xFF6D4C41), Color(0xFFD7CCC8)))
    SimplePhotoFilterPreset.Matte -> Brush.linearGradient(listOf(Color(0xFF78909C), Color(0xFFCFD8DC)))
    SimplePhotoFilterPreset.Dramatic -> Brush.linearGradient(listOf(Color(0xFF1A237E), Color(0xFF424242)))
}
