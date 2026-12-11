package com.vayunmathur.translate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.translate.data.TranslationRecord
import com.vayunmathur.translate.domain.Languages
import com.vayunmathur.translate.platform.HistoryActions
import com.vayunmathur.translate.platform.HistoryUiState
import com.vayunmathur.translate.platform.LanguagePickerActions
import com.vayunmathur.translate.platform.LanguagePickerUiState
import com.vayunmathur.translate.platform.MicState
import com.vayunmathur.translate.platform.TextTranslateActions
import com.vayunmathur.translate.platform.TextTranslateUiState

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Store listing images for `:translate`, rendered from Compose previews instead of from an
 * instrumented test on a device. See `common-conventions-preview-metadata`.
 *
 * `./gradlew :translate:metadata` renders these and copies the PNGs into
 * `metadata_data/photos/translate/`, where `release.sh` picks them up.
 *
 * Three things to keep in mind when editing:
 *
 *  - Order comes from the function names. The generated PNG filenames embed them, so
 *    `Preview1Translated`/`Preview2Listening`/... sort into listing order.
 *  - Each preview needs @PreviewTest as well as @Preview. @Preview alone renders in Studio
 *    but is not collected as a screenshot test, which surfaces as "did not discover any
 *    tests". Previews must also be class members, not top-level functions, for the same
 *    reason: the engine discovers them as JUnit tests.
 *  - Everything is a literal. The translations below are written out rather than produced
 *    by the NLLB-200 model, which is a ~620 MB runtime download that no preview can load.
 *
 * Coverage: every route has a capture. `Text` uses the text screen in its
 * translated/listening/translating variants, `LanguagePicker` and `History`
 * their screens, and `Camera`/`Image` the shared [CameraOverlay] slice over a
 * fixed dark stage: Layoutlib cannot open a CameraX viewfinder or decode a
 * picked image URI, but the overlay plates and language bar those routes draw
 * over the feed/image render from fixed literals.
 */
class MetadataPreviews {
    @PreviewTest
    @Preview(name = "1-text", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Translated() {
        DynamicTheme(darkTheme = true) {
            TextTranslateScreen(
                state =
                    TextTranslateUiState(
                        sourceLang = "en",
                        targetLang = "es",
                        translationAvailable = true,
                        inputText =
                            "Everything here runs on your phone. No account, no cloud, " +
                                "and no network after the model is installed.",
                        outputText =
                            "Todo aquí funciona en tu teléfono. Sin cuenta, sin nube, " +
                                "y sin red después de instalar el modelo.",
                    ),
                actions = TextTranslateActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-text-listening", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Listening() {
        DynamicTheme(darkTheme = true) {
            TextTranslateScreen(
                state =
                    TextTranslateUiState(
                        sourceLang = "auto",
                        targetLang = "ja",
                        translationAvailable = true,
                        inputText = "Where is the nearest train station?",
                        outputText = "最寄りの駅はどこですか？",
                        micState = MicState.LISTENING,
                    ),
                actions = TextTranslateActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-text-translating", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Translating() {
        DynamicTheme(darkTheme = true) {
            TextTranslateScreen(
                state =
                    TextTranslateUiState(
                        sourceLang = "de",
                        targetLang = "fr",
                        translationAvailable = true,
                        inputText = "Die Bibliothek schließt um achtzehn Uhr.",
                        isTranslating = true,
                    ),
                actions = TextTranslateActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-language-picker", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4LanguagePicker() {
        DynamicTheme(darkTheme = true) {
            LanguagePickerScreen(
                state =
                    LanguagePickerUiState(
                        forSource = true,
                        selectedCode = "auto",
                        recents =
                            listOf(
                                Languages.byCode("es"),
                                Languages.byCode("fr"),
                                Languages.byCode("de"),
                            ),
                    ),
                actions = LanguagePickerActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-history", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5History() {
        DynamicTheme(darkTheme = true) {
            HistoryScreen(
                state =
                    HistoryUiState(
                        records =
                            listOf(
                                TranslationRecord(
                                    id = 1,
                                    sourceText = "Where is the nearest train station?",
                                    translatedText = "¿Dónde está la estación de tren más cercana?",
                                    sourceLang = "en",
                                    targetLang = "es",
                                    isFavorite = true,
                                ),
                                TranslationRecord(
                                    id = 2,
                                    sourceText = "Die Bibliothek schließt um achtzehn Uhr.",
                                    translatedText = "La bibliothèque ferme à dix-huit heures.",
                                    sourceLang = "de",
                                    targetLang = "fr",
                                ),
                            ),
                    ),
                actions = HistoryActions.Noop,
            )
        }
    }

    /** One detected line as the camera/image routes draw it: corners in frame pixels. */
    private fun overlayBox(
        text: String,
        top: Float,
    ) = OverlayBox(
        corners =
            listOf(
                Offset(90f, top),
                Offset(990f, top),
                Offset(990f, top + 130f),
                Offset(90f, top + 130f),
            ),
        text = text,
    )

    @PreviewTest
    @Preview(name = "6-camera", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Camera() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(Color(0xFF202124))) {
                CameraOverlay(
                    overlays = listOf(overlayBox("Nearest station", 640f), overlayBox("Tickets", 840f)),
                    translations = mapOf("Nearest station" to "Estación más cercana", "Tickets" to "Billetes"),
                    translationAvailable = true,
                    frameW = 1080,
                    frameH = 2340,
                    viewW = 1080,
                    viewH = 2340,
                    sourceLang = "en",
                    targetLang = "es",
                    paused = false,
                    onTogglePaused = {},
                    torchOn = false,
                    onToggleTorch = {},
                    onBack = {},
                    onOpenLanguagePicker = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "7-image", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7Image() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(Color(0xFF202124))) {
                CameraOverlay(
                    overlays = listOf(overlayBox("Nearest station", 640f), overlayBox("Tickets", 840f)),
                    translations = mapOf("Nearest station" to "Estación más cercana", "Tickets" to "Billetes"),
                    translationAvailable = true,
                    frameW = 1080,
                    frameH = 2340,
                    viewW = 1080,
                    viewH = 2340,
                    sourceLang = "en",
                    targetLang = "es",
                    paused = false,
                    onTogglePaused = {},
                    torchOn = false,
                    onToggleTorch = {},
                    onBack = {},
                    onOpenLanguagePicker = {},
                    showCaptureControls = false,
                )
            }
        }
    }
}
