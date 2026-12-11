package com.vayunmathur.speech.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class SpeechDeepAuditUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val languages =
        listOf(
            TtsVoiceUiState("en", "en-US", "English", "English"),
            TtsVoiceUiState("de", "de-DE", "Deutsch", "German"),
            TtsVoiceUiState("fr", "fr-FR", "Français", "French"),
        )

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun expandedWidthRendersTwoColumnSetupAndTestLayout() {
        rule.setContent {
            DynamicTheme(darkTheme = false) {
                SpeechSetupScreen(
                    state =
                        SpeechSetupUiState(
                            modelReady = true,
                            hasMic = true,
                            isRecognizerDefault = true,
                            ttsModelReady = true,
                            isTtsDefault = true,
                            ttsVoices = languages,
                            currentTestLang = "en",
                        ),
                    actions = SpeechSetupActions.Noop,
                )
            }
        }
        val stepBounds = rule.onNodeWithText("1. Microphone access  ✓").getBoundsInRoot()
        val testBounds = rule.onNodeWithText("Try it").getBoundsInRoot()
        assertTrue(
            testBounds.left > stepBounds.right,
            "expected Try it column ($testBounds) to the right of steps column ($stepBounds)",
        )
    }

    @Test
    fun selectedTtsLanguageSurvivesStateRestoration() {
        val restorationTester = StateRestorationTester(rule)
        restorationTester.setContent {
            DynamicTheme(darkTheme = false) {
                SpeechSetupScreen(
                    state =
                        SpeechSetupUiState(
                            modelReady = true,
                            hasMic = true,
                            ttsModelReady = true,
                            ttsVoices = languages,
                            currentTestLang = "en",
                        ),
                    actions = SpeechSetupActions.Noop,
                )
            }
        }
        rule.onNodeWithText("English").performScrollTo()
        rule.onNodeWithText("English").performClick()
        rule.onNodeWithText("Français · French (fr)").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Français (French)").assertIsDisplayed()

        restorationTester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText("Français (French)").performScrollTo()
        rule.onNodeWithText("Français (French)").assertIsDisplayed()
    }

    @Test
    fun headingsLiveRegionsAndSelectorSemanticsArePresent() {
        rule.setContent {
            DynamicTheme(darkTheme = false) {
                SpeechSetupScreen(
                    state =
                        SpeechSetupUiState(
                            modelReady = false,
                            hasMic = false,
                            ttsModelReady = true,
                            ttsVoices = languages,
                            currentTestLang = "en",
                        ),
                    actions = SpeechSetupActions.Noop,
                )
            }
        }

        val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        rule.onNodeWithText("Install looks damaged").assert(isHeading)
        rule.onNodeWithText("1. Microphone access").assert(isHeading)
        rule.onNodeWithText("1. Microphone access").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not completed"),
        )
        rule.onNodeWithText("Try it").performScrollTo()
        rule.onNodeWithText("Try it").assert(isHeading)
        rule.onNodeWithText("Try the voice").performScrollTo()
        rule.onNodeWithText("Try the voice").assert(isHeading)

        rule.onNodeWithText("English").performScrollTo()
        rule.onNodeWithText("English").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList),
        )
        rule.onNodeWithText("English").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Voice language"),
        )

        // Trigger TTS error status and verify assertive live region on status message.
        rule.onNodeWithText("Speak sample").performScrollTo()
        rule.onNodeWithText("Speak sample").performClick()
        rule.waitForIdle()
        val hasStatusLiveRegion =
            runCatching {
                rule.onNodeWithText("Loading…").assert(
                    SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
                )
                true
            }.getOrDefault(false) ||
                runCatching {
                    rule.onNodeWithText("Engine failed to start.").assert(
                        SemanticsMatcher.expectValue(
                            SemanticsProperties.LiveRegion,
                            LiveRegionMode.Assertive,
                        ),
                    )
                    true
                }.getOrDefault(false)
        assertTrue(hasStatusLiveRegion, "expected live region on TTS status")
    }

    @Test
    fun settingsLauncherFallsBackAndReportsMessageWhenAllFail() {
        val baseContext: Context = ApplicationProvider.getApplicationContext()
        val attempted = mutableListOf<String?>()
        val fallbackContext =
            object : ContextWrapper(baseContext) {
                override fun startActivity(intent: Intent) {
                    attempted += intent.action
                    if (intent.action != Settings.ACTION_SETTINGS) {
                        throw ActivityNotFoundException("missing ${intent.action}")
                    }
                }
            }
        val launched =
            launchFirstSettingsIntent(
                context = fallbackContext,
                candidates =
                    listOf(
                        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
                        Intent(Settings.ACTION_LOCALE_SETTINGS),
                        Intent(Settings.ACTION_SETTINGS),
                    ),
                failureMessage = "Unable to open system settings.",
            )
        assertTrue(launched)
        assertEquals(
            listOf<String?>(
                Settings.ACTION_VOICE_INPUT_SETTINGS,
                Settings.ACTION_LOCALE_SETTINGS,
                Settings.ACTION_SETTINGS,
            ),
            attempted,
        )

        val alwaysFailingContext =
            object : ContextWrapper(baseContext) {
                override fun startActivity(intent: Intent): Unit = throw ActivityNotFoundException("no settings")
            }
        val message =
            runBlocking {
                val deferred = async { AppMessages.messages.first() }
                // Yield briefly so collector subscribes before emit.
                kotlinx.coroutines.yield()
                val ok =
                    launchFirstSettingsIntent(
                        context = alwaysFailingContext,
                        candidates = listOf(Intent(Settings.ACTION_SETTINGS)),
                        failureMessage = "Unable to open system settings.",
                    )
                assertFalse(ok)
                deferred.await()
            }
        assertEquals("Unable to open system settings.", message.text)
    }
}
