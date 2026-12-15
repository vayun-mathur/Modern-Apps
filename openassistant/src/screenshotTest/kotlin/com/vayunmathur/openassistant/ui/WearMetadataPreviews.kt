package com.vayunmathur.openassistant.ui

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
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.openassistant.domain.WearQueryState

/** Round watch, 454x454px class (227dp at 320dpi). */
private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

/**
 * Store listing images for `:openassistant` (watch experience) — the one
 * voice-query screen in its resting, thinking and speaking states.
 * Fixtures are literals: previews run with no recognizer, no conduit and
 * no text-to-speech, which is what makes the images reproducible.
 * `./gradlew :openassistant:metadata` copies renders into
 * `metadata_data/photos/openassistant/wear/`.
 */
class WearMetadataPreviews {
    @PreviewTest
    @Preview(name = "1-wear-idle-round", device = ROUND, group = "wear")
    @Composable
    fun Preview1WearIdleRound() {
        RoundPreview {
            WearAssistantScreen(
                state = WearQueryState.Idle,
                linkState = WearLinkState.Connected("Pixel"),
                onMicTap = {},
                onStopSpeakingTap = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-wear-thinking-round", device = ROUND, group = "wear")
    @Composable
    fun Preview2WearThinkingRound() {
        RoundPreview {
            WearAssistantScreen(
                state = WearQueryState.Thinking("What is the weather like today?"),
                linkState = WearLinkState.Connected("Pixel"),
                onMicTap = {},
                onStopSpeakingTap = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-wear-speaking-round", device = ROUND, group = "wear")
    @Composable
    fun Preview3WearSpeakingRound() {
        RoundPreview {
            WearAssistantScreen(
                state =
                    WearQueryState.Speaking(
                        query = "What is the weather like today?",
                        answer = "Sunny and 21 degrees, with a light breeze this afternoon.",
                    ),
                linkState = WearLinkState.Connected("Pixel"),
                onMicTap = {},
                onStopSpeakingTap = {},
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
