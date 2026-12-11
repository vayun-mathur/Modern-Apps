package com.vayunmathur.translate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.ui.FadeVisibility
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFlashOff
import com.vayunmathur.library.ui.IconFlashOn
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.translate.R
import com.vayunmathur.translate.domain.Languages
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

private val OVERLAY_CONTROL_BAR_MAX_WIDTH = 560.dp

/** Overlay plates for the detected lines plus the top/bottom control bars. */
@Composable
internal fun CameraOverlay(
    overlays: List<OverlayBox>,
    translations: Map<String, String>,
    translationAvailable: Boolean,
    frameW: Int,
    frameH: Int,
    viewW: Int,
    viewH: Int,
    sourceLang: String,
    targetLang: String,
    paused: Boolean,
    onTogglePaused: () -> Unit,
    torchOn: Boolean,
    onToggleTorch: () -> Unit,
    onBack: () -> Unit,
    onOpenLanguagePicker: (Boolean) -> Unit,
    // False on the gallery-image screen, which has no live capture to pause or torch.
    showCaptureControls: Boolean = true,
) {
    // Draw plates first so the top/bottom controls always sit above detected text.
    CameraOverlayPlates(
        overlays = overlays,
        translations = translations,
        translationAvailable = translationAvailable,
        frameW = frameW,
        frameH = frameH,
        viewW = viewW,
        viewH = viewH,
    )
    CameraOverlayChrome(
        translationAvailable = translationAvailable,
        sourceLang = sourceLang,
        targetLang = targetLang,
        paused = paused,
        onTogglePaused = onTogglePaused,
        torchOn = torchOn,
        onToggleTorch = onToggleTorch,
        onBack = onBack,
        onOpenLanguagePicker = onOpenLanguagePicker,
        showCaptureControls = showCaptureControls,
    )
}

/** Translated text plates mapped onto the visible frame/image rect. */
@Composable
internal fun CameraOverlayPlates(
    overlays: List<OverlayBox>,
    translations: Map<String, String>,
    translationAvailable: Boolean,
    frameW: Int,
    frameH: Int,
    viewW: Int,
    viewH: Int,
) {
    val density = LocalDensity.current
    if (frameW > 0 && frameH > 0 && viewW > 0 && viewH > 0) {
        val sx = viewW.toFloat() / frameW
        val sy = viewH.toFloat() / frameH
        overlays.forEach { ob ->
            if (ob.corners.size < 4) return@forEach
            val label =
                translations[ob.text]
                    ?: if (translationAvailable) return@forEach else ob.text
            val p = ob.corners.map { Offset(it.x * sx, it.y * sy) }
            val runX = p[1].x - p[0].x
            val runY = p[1].y - p[0].y
            val w = hypot(runX, runY)
            val h = hypot(p[3].x - p[0].x, p[3].y - p[0].y)
            if (w <= 0f || h <= 0f) return@forEach
            val angle = (atan2(runY, runX) * 180f / PI).toFloat()
            Box(
                modifier =
                    Modifier
                        .offset { IntOffset(p[0].x.roundToInt(), p[0].y.roundToInt()) }
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0f)
                            rotationZ = angle
                        }.size(
                            width = with(density) { w.toDp() },
                            height = with(density) { h.toDp() },
                        ).clip(RoundedCornerShape(4.dp))
                        .background(Color(0xF2000000))
                        .padding(horizontal = 3.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = label,
                    style = TextStyle(color = Color.White, textAlign = TextAlign.Center),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    autoSize =
                        TextAutoSize.StepBased(
                            minFontSize = 6.sp,
                            maxFontSize = 24.sp,
                            stepSize = 0.5.sp,
                        ),
                )
            }
        }
    }
}

/** Fullscreen top bar (back + optional model banner) and bottom language/capture bar. */
@Composable
internal fun CameraOverlayChrome(
    translationAvailable: Boolean,
    sourceLang: String,
    targetLang: String,
    paused: Boolean,
    onTogglePaused: () -> Unit,
    torchOn: Boolean,
    onToggleTorch: () -> Unit,
    onBack: () -> Unit,
    onOpenLanguagePicker: (Boolean) -> Unit,
    showCaptureControls: Boolean = true,
) {
    val sourceRole = stringResource(R.string.select_source_language)
    val targetRole = stringResource(R.string.select_target_language)

    // Top bar: back button beside optional status pill so they never overlap.
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.background(Color(0x99000000), RoundedCornerShape(24.dp)),
        ) {
            IconBack(tint = Color.White)
        }
        if (!translationAvailable) {
            Text(
                text = stringResource(R.string.translation_model_not_installed_showing),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .weight(1f, fill = false)
                        .background(Color(0xB3000000), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }

    // Bottom controls: capped floating dock so tablets/foldables don't stretch
    // controls edge-to-edge while phones remain full width.
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            modifier =
                Modifier
                    .navigationBarsPadding()
                    .widthIn(max = OVERLAY_CONTROL_BAR_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(12.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(24.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LanguageFieldButton(
                label = Languages.displayName(sourceLang),
                roleDescription = sourceRole,
                onClick = { onOpenLanguagePicker(true) },
                modifier = Modifier.weight(1f),
            )
            FadeVisibility(visible = showCaptureControls) {
                Row {
                    IconButton(onClick = onTogglePaused) {
                        if (paused) IconPlay(tint = Color.White) else IconPause(tint = Color.White)
                    }
                    IconButton(onClick = onToggleTorch) {
                        if (torchOn) IconFlashOn(tint = Color.White) else IconFlashOff(tint = Color.White)
                    }
                }
            }
            LanguageFieldButton(
                label = Languages.displayName(targetLang),
                roleDescription = targetRole,
                onClick = { onOpenLanguagePicker(false) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * A language field inside the camera bottom bar: white text on the bar's black pill,
 * opening the full-screen picker. Carries its own minimum touch target so the narrow
 * width doesn't make it hard to hit.
 */
@Composable
internal fun LanguageFieldButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    roleDescription: String? = null,
) {
    TextButton(
        onClick = onClick,
        modifier =
            modifier
                .heightIn(min = 48.dp)
                .let { base ->
                    if (roleDescription != null) {
                        base.semantics { stateDescription = roleDescription }
                    } else {
                        base
                    }
                },
    ) {
        Text(
            text = label,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
