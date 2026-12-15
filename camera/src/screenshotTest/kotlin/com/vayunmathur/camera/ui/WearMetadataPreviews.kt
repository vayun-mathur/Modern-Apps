package com.vayunmathur.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.wear.compose.material.MaterialTheme
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.wearlink.camera.WearCameraState

/** Round watch, 454x454px class (227dp at 320dpi). */
private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

private val fixtureState = WearCameraState(
    mode = "PHOTO",
    zoomRatio = 1f,
    zoomPresets = listOf(0.5f, 1f, 2f, 5f),
    zoomMin = 0.5f,
    zoomMax = 5f,
    flash = "AUTO",
    hasFlashUnit = true,
    torch = false,
    timerSeconds = 0,
    lastCaptureKind = "Photo",
    phoneOpen = true,
)

/**
 * Store listing images for `:camera` (watch experience) — the two watch
 * screens (open-in-phone while the phone app is closed, viewfinder +
 * capture while it is open).
 *
 * Exception (honest, not faked): the viewfinder's live frame is a JPEG
 * streamed from the phone camera; Layoutlib has no phone camera, so the
 * viewfinder capture renders the empty viewfinder with only the capture
 * button visible — no synthetic camera image is invented.
 * `./gradlew :camera:metadata` copies renders into `metadata_data/photos/camera/wear/`.
 */
class WearMetadataPreviews {

    @PreviewTest
    @Preview(name = "1-open-in-phone-round", device = ROUND, group = "wear")
    @Composable
    fun Preview1OpenInPhoneRound() {
        RoundPreview { WearOpenOnPhoneContent(onOpenOnPhone = {}) }
    }

    @PreviewTest
    @Preview(name = "2-viewfinder-round", device = ROUND, group = "wear")
    @Composable
    fun Preview2ViewfinderRound() {
        RoundPreview {
            WearViewfinderContent(state = fixtureState, bitmap = null, rotation = 0, onCapture = {})
        }
    }

    @PreviewTest
    @Preview(name = "3-viewfinder-video-round", device = ROUND, group = "wear")
    @Composable
    fun Preview3ViewfinderVideoRound() {
        RoundPreview {
            WearViewfinderContent(
                state = fixtureState.copy(mode = "VIDEO"),
                bitmap = null,
                rotation = 0,
                onCapture = {},
            )
        }
    }
}

/** Round-watch framing: clip Layoutlib's rectangular canvas to the watch shape. */
@Composable
private fun RoundPreview(content: @Composable () -> Unit) {
    PreviewStringCapture {
        MaterialTheme {
            Box(Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colors.background)) { content() }
        }
    }
}
