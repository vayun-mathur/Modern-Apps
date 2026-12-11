package com.vayunmathur.tuner.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.data.AnalysisRange
import com.vayunmathur.tuner.data.Instrument
import com.vayunmathur.tuner.data.InstrumentKind
import com.vayunmathur.tuner.data.KeyboardSpec
import com.vayunmathur.tuner.data.StringSpec
import com.vayunmathur.tuner.domain.ChordLabel
import com.vayunmathur.tuner.domain.ChordName
import com.vayunmathur.tuner.domain.ChordPresentation
import com.vayunmathur.tuner.domain.ChordQuality
import com.vayunmathur.tuner.domain.ChordReading
import com.vayunmathur.tuner.domain.ChordTier
import com.vayunmathur.tuner.domain.DetectedNote
import com.vayunmathur.tuner.domain.TuningBand
import com.vayunmathur.tuner.domain.Voicing
import com.vayunmathur.tuner.platform.CaptureFailure
import com.vayunmathur.tuner.platform.ChordUiState
import com.vayunmathur.tuner.platform.NoteReadout
import com.vayunmathur.tuner.platform.NoteUiState
import com.vayunmathur.tuner.platform.TunerUiState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertTrue

/** Accessibility semantics, retry recovery, and expanded wide-screen layout tests for tuner UI. */
@RunWith(RobolectricTestRunner::class)
class TunerAuditUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun str(
        id: Int,
        vararg args: Any,
    ): String = context.getString(id, *args)

    private val guitar =
        Instrument(
            id = "guitar-standard",
            familyId = "guitar",
            kind = InstrumentKind.FRETTED,
            strings =
                listOf(
                    StringSpec(40, "E"),
                    StringSpec(45, "A"),
                    StringSpec(50, "D"),
                    StringSpec(55, "G"),
                    StringSpec(59, "B"),
                    StringSpec(64, "E"),
                ),
            fretCount = 15,
            analysis = AnalysisRange(70.0, 1400.0),
        )

    private val piano =
        Instrument(
            id = "piano",
            familyId = "piano",
            kind = InstrumentKind.KEYBOARD,
            keyboard = KeyboardSpec(21, 108),
            analysis = AnalysisRange(27.0, 4200.0),
        )

    @Test
    fun tuningMeterDescribesIdleInTuneSharpFlatAndHeldStates() {
        composeRule.setContent {
            TuningMeter(cents = null, band = TuningBand.OUT)
        }
        composeRule.onNodeWithContentDescription(str(R.string.meter_description_idle)).assertExists()
    }

    @Test
    fun tuningMeterDescribesSharpAndHeldCents() {
        composeRule.setContent {
            TuningMeter(cents = 4.2, band = TuningBand.CLOSE)
            TuningMeter(cents = -8.5, band = TuningBand.OUT)
            TuningMeter(cents = 0.2, band = TuningBand.IN_TUNE)
            TuningMeter(cents = -3.0, band = TuningBand.CLOSE, stale = true)
        }
        composeRule.onNodeWithContentDescription(str(R.string.meter_description_sharp, "4.2")).assertExists()
        composeRule.onNodeWithContentDescription(str(R.string.meter_description_flat, "8.5")).assertExists()
        composeRule.onNodeWithContentDescription(str(R.string.meter_description_in_tune)).assertExists()
        composeRule.onNodeWithContentDescription(str(R.string.meter_description_held, "-3.0")).assertExists()
    }

    @Test
    fun noteScreenExposesLiveRegionsNoNoteLabelAndRetryAction() {
        var retried = false
        val failed =
            TunerUiState(
                instrument = guitar,
                instruments = listOf(guitar, piano),
                failure = CaptureFailure.UNAVAILABLE,
            )
        composeRule.setContent {
            NoteScreen(state = failed, onRetry = { retried = true })
        }
        composeRule
            .onNodeWithContentDescription(str(R.string.note_none))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        composeRule
            .onNodeWithText(str(R.string.capture_unavailable))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        composeRule.onNodeWithText(str(R.string.retry)).performClick()
        assertTrue(retried)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun noteScreenRendersTwoPaneWideLayout() {
        val state =
            TunerUiState(
                instrument = guitar,
                instruments = listOf(guitar, piano),
                listening = true,
                note = NoteUiState(NoteReadout(69, "A", 4, 440.0, 0.3, TuningBand.IN_TUNE)),
            )
        composeRule.setContent { NoteScreen(state = state) }
        composeRule.onNodeWithText("A4").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.in_tune)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(str(R.string.meter_description_in_tune)).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun chordScreenRendersWideLayoutWithHeadingsLiveRegionAndDiagramState() {
        val reading =
            ChordReading(
                notes = listOf(DetectedNote(60, 1.0), DetectedNote(64, 0.9), DetectedNote(67, 0.8)),
                bass = 48,
                bassConfidence = 0.9f,
                label = ChordLabel.Chord(ChordName(0, ChordQuality.MAJOR)),
                alternates = emptyList(),
                confidence = 0.95f,
                tier = ChordTier.CONFIRMED,
                presentation = ChordPresentation.CONFIDENT,
            )
        val voicing = Voicing(listOf(-1, 3, 2, 0, 1, 0), null, 3, listOf(48, 52, 55, 60, 64), 1.0, true)
        val state =
            TunerUiState(
                instrument = guitar,
                instruments = listOf(guitar, piano),
                listening = true,
                chord = ChordUiState(reading = reading, voicings = listOf(voicing)),
            )
        composeRule.setContent { ChordScreen(state = state, onSelectInstrument = {}) }
        composeRule
            .onNodeWithText("C")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        composeRule
            .onNodeWithText(str(R.string.notes_detected))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule
            .onNodeWithText(str(R.string.shapes_heading))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule
            .onNodeWithContentDescription(str(R.string.diagram_description))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun chordScreenFailureRetryInvokesCallback() {
        var retried = false
        val failed =
            TunerUiState(
                instrument = guitar,
                instruments = listOf(guitar, piano),
                failure = CaptureFailure.UNAVAILABLE,
            )
        composeRule.setContent {
            ChordScreen(state = failed, onSelectInstrument = {}, onRetry = { retried = true })
        }
        composeRule.onNodeWithText(str(R.string.retry)).performClick()
        assertTrue(retried)
    }

    @Test
    fun pianoKeyboardPublishesHighlightedNotesStateDescription() {
        composeRule.setContent {
            PianoKeyboard(notes = listOf(60, 64, 67))
        }
        composeRule
            .onNodeWithContentDescription(str(R.string.piano_description))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "C4, E4, G4"))
    }
}
