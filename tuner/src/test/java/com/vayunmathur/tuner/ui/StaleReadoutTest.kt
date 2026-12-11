package com.vayunmathur.tuner.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.data.AnalysisRange
import com.vayunmathur.tuner.data.Instrument
import com.vayunmathur.tuner.data.InstrumentKind
import com.vayunmathur.tuner.data.StringSpec
import com.vayunmathur.tuner.domain.TuningBand
import com.vayunmathur.tuner.platform.NoteReadout
import com.vayunmathur.tuner.platform.NoteUiState
import com.vayunmathur.tuner.platform.TunerUiState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test

/**
 * A held reading must not be presented as a live one.
 *
 * The ViewModel marks a readout [NoteReadout.stale] from the first silent frame after a
 * detection until the hold expires (~112 hops at 512 samples / 48 kHz, so about 1.2 s).
 * Before the fix the Note screen never read that flag: an exactly in-tune A4 (440.0 Hz,
 * 0.0 cents) that had stopped sounding kept rendering "In tune" in the live colour for the
 * whole hold, indistinguishable from a string still sounding at 440.0 Hz.
 */
@RunWith(RobolectricTestRunner::class)
class StaleReadoutTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun str(
        id: Int,
        vararg a: Any,
    ): String = context.getString(id, *a)

    private val guitar =
        Instrument(
            id = "guitar",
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
            fretCount = 12,
            analysis = AnalysisRange(80.0, 1200.0),
        )

    private fun state(readout: NoteReadout) =
        TunerUiState(
            instrument = guitar,
            instruments = listOf(guitar),
            listening = true,
            note = NoteUiState(readout),
        )

    @Test
    fun liveInTuneReadoutShowsTheLiveVerdict() {
        val readout = NoteReadout(69, "A", 4, 440.0, 0.0, TuningBand.IN_TUNE)
        composeRule.setContent { NoteScreen(state(readout)) }
        composeRule.onNodeWithText("A4").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.in_tune)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.reading_held)).assertDoesNotExist()
    }

    @Test
    fun staleInTuneReadoutIsMarkedHeldNotLive() {
        val readout = NoteReadout(69, "A", 4, 440.0, 0.0, TuningBand.IN_TUNE, stale = true)
        composeRule.setContent { NoteScreen(state(readout)) }
        composeRule.onNodeWithText("A4").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.reading_held)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.in_tune)).assertDoesNotExist()
    }

    @Test
    fun staleOutOfTuneReadoutIsMarkedHeldNotCents() {
        val readout = NoteReadout(69, "A", 4, 445.0, 19.6, TuningBand.OUT, stale = true)
        composeRule.setContent { NoteScreen(state(readout)) }
        composeRule.onNodeWithText(str(R.string.reading_held)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.cents_value, "+19.6")).assertDoesNotExist()
    }
}
