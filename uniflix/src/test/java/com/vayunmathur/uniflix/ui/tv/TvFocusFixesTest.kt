package com.vayunmathur.uniflix.ui.tv

import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.uniflix.domain.SubtitleTrack
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Focus regressions for the TV picker/dialog/grid fixes (T1-T4, T8). */
@RunWith(RobolectricTestRunner::class)
class TvFocusFixesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertFocused(text: String) {
        composeRule.waitUntil(5_000) {
            runCatching {
                composeRule.onNode(hasText(text) and hasClickAction()).assertIsFocused()
                true
            }.getOrDefault(false)
        }
        composeRule.onNode(hasText(text) and hasClickAction()).assertIsFocused()
    }

    @Test fun serverPickerFocusesSelectedRow() {
        composeRule.setContent {
            DynamicTheme {
                TvServerPickerDialog(
                    servers = listOf("Alpha", "Beta"),
                    selectedTitle = "Beta",
                    onDismiss = {},
                    onSelect = {},
                )
            }
        }
        assertFocused("Beta")
    }

    @Test fun subtitlePickerFocusesOffWhenNothingSelected() {
        composeRule.setContent {
            DynamicTheme {
                TvSubtitlePickerDialog(
                    subtitles = listOf(SubtitleTrack("en", "English", "https://x/en.vtt")),
                    selected = null,
                    onDismiss = {},
                    onSelect = {},
                )
            }
        }
        assertFocused("Off")
    }

    @Test fun addAddonDialogFocusesUrlField() {
        composeRule.setContent {
            DynamicTheme {
                TvAddAddonDialog(
                    adding = false,
                    onDismiss = {},
                    onConfirm = {},
                    onImportJs = {},
                )
            }
        }
        assertFocused("Addon URL")
    }

    @Test fun qualityPickerFocusesSelectedHeight() {
        composeRule.setContent {
            DynamicTheme {
                TvQualityPickerDialog(
                    heights = listOf(1080, 720),
                    selectedHeight = 720,
                    onDismiss = {},
                    onSelect = {},
                )
            }
        }
        assertFocused("720p")
    }
}
