package com.vayunmathur.translate.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.translate.data.TranslateRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Text translation journey: input entry, Clear button reset, real translation
 * output actions (Copy / Speak / Save favorite) when weights are loaded, honest
 * terminal translator-failure + Retry state when weights are not loadable, and
 * Mic FAB feedback.
 */
@RunWith(AndroidJUnit4::class)
class TranslateTextTest {
    private lateinit var harness: TranslateE2eHarness

    @Before
    fun setUp() {
        harness = TranslateE2eHarness()
        harness.grantAllPermissions()
        harness.prepareGatePass()
        harness.clearAllHistory()
        harness.resetLanguages(source = "en", target = "es")
    }

    @After
    fun tearDown() {
        harness.clearAllHistory()
        harness.resetLanguages()
        harness.cleanup()
    }

    @Test
    fun typeText_clearButtonResetsInputAndDisappears() {
        harness.launchMain()
        harness.awaitTextScreen()

        assertNull(
            "Clear button must not appear while input is empty",
            harness.device.findObject(By.desc(TranslateE2eHarness.DESC_CLEAR)),
        )
        val inputField = findInputField()
        inputField.click()
        inputField.setText(CLEAR_TEST_INPUT)

        assertNotNull(
            "typed text never appeared in input field",
            harness.device.wait(Until.findObject(By.text(CLEAR_TEST_INPUT)), TranslateE2eHarness.SHORT_TIMEOUT_MS),
        )
        val clearButton =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_CLEAR)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Clear button never appeared after typing", clearButton)

        harness.clickCenter(clearButton)
        assertTrue(
            "Clear button did not disappear after clearing input",
            harness.waitUntil(TranslateE2eHarness.SHORT_TIMEOUT_MS) {
                if (harness.device.findObject(By.desc(TranslateE2eHarness.DESC_CLEAR)) == null) true else null
            } == true,
        )
        assertNull(
            "cleared text still visible in input field",
            harness.device.findObject(By.text(CLEAR_TEST_INPUT)),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun typeText_showsTranslationActionsOrHonestFailureWithRetry() {
        harness.launchMain()
        harness.awaitTextScreen()

        val inputField = findInputField()
        inputField.click()
        inputField.setText(TRANSLATE_INPUT)
        assertNotNull(
            "typed text never appeared in input field",
            harness.device.wait(Until.findObject(By.text(TRANSLATE_INPUT)), TranslateE2eHarness.SHORT_TIMEOUT_MS),
        )

        val terminalMarker =
            harness.waitAnyText(
                TranslateE2eHarness.TRANSLATION_HEADER,
                TranslateE2eHarness.TRANSLATOR_LOAD_FAILED,
                timeoutMs = TranslateE2eHarness.SCREEN_TIMEOUT_MS,
            )
        assertNotNull(
            "neither Translation card nor terminal translator failure appeared",
            terminalMarker,
        )

        if (terminalMarker?.text == TranslateE2eHarness.TRANSLATION_HEADER) {
            verifyReadyTranslationActions()
        } else {
            verifyFailedTranslatorRetry()
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun micFab_startsListeningOrReportsHonestSpeechError() {
        harness.launchMain()
        harness.awaitTextScreen()

        val micFab =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_MIC)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Mic FAB not found", micFab)
        harness.clickCenter(micFab)

        val expected =
            buildList {
                add(TranslateE2eHarness.LISTENING)
                add(TranslateE2eHarness.TRANSCRIBING)
                addAll(TranslateE2eHarness.SPEECH_ERROR_TEXTS)
            }.toTypedArray()
        val outcome = harness.waitAnyText(*expected, timeoutMs = TranslateE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("tapping Mic produced neither listening status nor honest speech error", outcome)

        // If speech capture started on this emulator, stop it cleanly.
        harness.device.findObject(By.desc(TranslateE2eHarness.DESC_STOP))?.let { stopFab ->
            harness.clickCenter(stopFab)
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private fun verifyReadyTranslationActions() {
        val output = pollRealOutputBelowHeader()
        assertNotNull("real translator never rendered non-empty output", output)
        assertTrue("translation output is blank", output!!.isNotBlank())
        assertFalse("translation output equals input", output.equals(TRANSLATE_INPUT, ignoreCase = true))

        // Copy button writes translated text to the system clipboard.
        val copyButton =
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.COPY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Copy button missing", copyButton)
        assertTrue("Copy button must be enabled with output", copyButton.isEnabled)
        harness.clickCenter(copyButton)
        val clipboard = harness.targetContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied =
            harness.waitUntil(TranslateE2eHarness.SHORT_TIMEOUT_MS) {
                val clip = clipboard.primaryClip
                val clipText = clip?.getItemAt(0)?.text?.toString()
                clipText?.takeIf { it == output }
            }
        assertEquals("clipboard did not receive translated output", output, copied)

        // Save button toggles to Saved and persists favorite flag in Room.
        val saveButton =
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.SAVE)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Save button missing", saveButton)
        assertTrue("Save button must be enabled once history row exists", saveButton.isEnabled)
        harness.clickCenter(saveButton)
        assertNotNull(
            "Save button did not flip to Saved",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.SAVED)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        val repo = TranslateRepository.get(harness.targetContext)
        val favoritedInDb =
            harness.waitUntil(TranslateE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking {
                    repo.favorites.first().firstOrNull { it.sourceText == TRANSLATE_INPUT }
                }
            }
        assertNotNull("favorite toggle was not persisted to TranslateRepository", favoritedInDb)

        // Speak button stays safe even when a TTS voice is absent.
        val speakButton = harness.device.findObject(By.text(TranslateE2eHarness.SPEAK))
        assertNotNull("Speak button missing", speakButton)
        assertTrue("Speak button must be enabled with output", speakButton.isEnabled)
        harness.clickCenter(speakButton)
    }

    private fun verifyFailedTranslatorRetry() {
        val retryButton =
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.RETRY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Retry button missing on failed translator card", retryButton)
        harness.clickCenter(retryButton)

        // After retry without real weights, loader terminates cleanly in Failed again.
        assertNotNull(
            "failed translator state did not settle after Retry",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.TRANSLATOR_LOAD_FAILED)),
                TranslateE2eHarness.SCREEN_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Retry button missing after retry settled",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.RETRY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
    }

    /**
     * Reads the translated body text positioned strictly between the
     * `"Translation"` card heading and the `"Copy"` action row, eliminating
     * false positives against toolbar titles, language buttons, or chrome labels.
     */
    private fun pollRealOutputBelowHeader(): String? {
        val (srcName, tgtName) = harness.languageBarPair()
        val excluded = NON_OUTPUT_LABELS + setOf(srcName, tgtName, TRANSLATE_INPUT)
        return harness.waitUntil(TranslateE2eHarness.TRANSLATE_TIMEOUT_MS) {
            val header =
                harness.device.findObject(By.text(TranslateE2eHarness.TRANSLATION_HEADER))
                    ?: return@waitUntil null
            val copyBtn =
                harness.device.findObject(By.text(TranslateE2eHarness.COPY))
                    ?: return@waitUntil null
            val minY = header.visibleBounds.bottom
            val maxY = copyBtn.visibleBounds.top
            harness.device
                .findObjects(By.clazz(TranslateE2eHarness.TEXT_VIEW_CLASS))
                .orEmpty()
                .filter { node ->
                    val cy = node.visibleBounds.centerY()
                    cy in minY..maxY
                }.mapNotNull { it.text?.trim() }
                .firstOrNull { text ->
                    text.isNotBlank() &&
                        excluded.none { label -> text.equals(label, ignoreCase = true) }
                }
        }
    }

    private fun findInputField() =
        checkNotNull(
            harness.device.wait(
                Until.findObject(By.clazz(TranslateE2eHarness.EDIT_TEXT_CLASS)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        ) { "translate input field never appeared" }

    private companion object {
        private const val CLEAR_TEST_INPUT = "Clear me please"
        private const val TRANSLATE_INPUT = "Hello world"

        private val NON_OUTPUT_LABELS =
            setOf(
                TranslateE2eHarness.APP_TITLE,
                TranslateE2eHarness.ENTER_TEXT,
                TranslateE2eHarness.TRANSLATION_HEADER,
                TranslateE2eHarness.TRANSLATION_PLACEHOLDER,
                TranslateE2eHarness.LOADING_TRANSLATOR,
                TranslateE2eHarness.TRANSLATOR_LOAD_FAILED,
                TranslateE2eHarness.RETRY,
                TranslateE2eHarness.COPY,
                TranslateE2eHarness.SPEAK,
                TranslateE2eHarness.SAVE,
                TranslateE2eHarness.SAVED,
                "\u2026",
            )
    }
}
