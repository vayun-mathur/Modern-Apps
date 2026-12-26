package com.vayunmathur.tuner.ui

import android.os.SystemClock
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.domain.ChordLabel
import com.vayunmathur.tuner.domain.ChordName
import com.vayunmathur.tuner.domain.ChordPresentation
import com.vayunmathur.tuner.domain.ChordQuality
import com.vayunmathur.tuner.domain.ChordReading
import com.vayunmathur.tuner.domain.ChordTier
import com.vayunmathur.tuner.domain.DetectedNote
import com.vayunmathur.tuner.domain.VoicingGenerator
import com.vayunmathur.tuner.platform.CaptureFailure
import com.vayunmathur.tuner.platform.ChordUiState
import com.vayunmathur.tuner.platform.TunerUiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic on-device instrumented UI tests for `ChordScreen`, `ChordShapesPager`,
 * `FretDiagram`, `PianoKeyboard`, and `InstrumentMenu` across all chord states and instruments.
 */
@RunWith(AndroidJUnit4::class)
class TunerChordStatesE2eTest {
    @After
    fun restoreOrientation() {
        runCatching {
            TunerE2eHarness.device.setOrientationNatural()
            TunerE2eHarness.device.unfreezeRotation()
        }
    }

    @Test
    fun chordScreen_guitarAndUkuleleVoicings_pagerSwipe_andEmptyShapes() {
        val catalog = TunerE2eHarness.loadCatalog()
        val guitar = TunerE2eHarness.guitar(catalog)
        val ukulele = TunerE2eHarness.ukulele(catalog)
        val cMajor = ChordName(0, ChordQuality.MAJOR)
        val cReading = confidentReading(ChordLabel.Chord(cMajor))
        val guitarVoicings = VoicingGenerator.generate(guitar, cMajor)
        val ukuleleVoicings = VoicingGenerator.generate(ukulele, cMajor)
        assertTrue("Guitar C major should produce multiple voicings", guitarVoicings.size > 1)
        assertTrue("Ukulele C major should produce multiple voicings", ukuleleVoicings.size > 1)

        val uiState =
            mutableStateOf(
                TunerUiState(
                    instrument = guitar,
                    instruments = catalog.instruments,
                    listening = true,
                    chord = ChordUiState(reading = cReading, voicings = guitarVoicings),
                ),
            )

        TunerE2eHarness.withComposeHost(
            content = {
                ChordScreen(
                    state = uiState.value,
                    onSelectInstrument = { selectedId ->
                        val nextInstrument = catalog.byId(selectedId)
                        uiState.value =
                            uiState.value.copy(
                                instrument = nextInstrument,
                                chord =
                                    ChordUiState(
                                        reading = cReading,
                                        voicings = VoicingGenerator.generate(nextInstrument, cMajor),
                                    ),
                            )
                    },
                )
            },
        ) {
            assertNotNull(TunerE2eHarness.waitText("C"))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.notes_detected)))
            assertNotNull(TunerE2eHarness.waitText("C4  E4  G4"))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.shapes_heading)))

            val diagramDesc = TunerE2eHarness.str(R.string.diagram_description)
            assertNotNull("Guitar fret diagram missing", TunerE2eHarness.waitDesc(diagramDesc))
            val guitarStateDesc = TunerE2eHarness.waitStateDescriptionForContentDescription(diagramDesc)
            assertNotNull("Guitar fret diagram must expose stateDescription", guitarStateDesc)
            assertTrue(
                "Guitar stateDescription should describe frets: $guitarStateDesc",
                guitarStateDesc!!.contains("fret"),
            )

            val initialPage = guitarVoicings.indexOfFirst { it.isPrimary }.coerceAtLeast(0)
            val initialCounter = TunerE2eHarness.str(R.string.shape_page, initialPage + 1, guitarVoicings.size)
            if (TunerE2eHarness.waitText(initialCounter, TunerE2eHarness.ABSENCE_TIMEOUT_MS) == null) {
                TunerE2eHarness.swipeUp()
            }
            assertNotNull(
                "Recommended badge missing on primary voicing",
                TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.shape_recommended)),
            )
            assertNotNull("Initial page counter '$initialCounter' missing", TunerE2eHarness.waitText(initialCounter))
            assertNotNull(
                "Initial page TalkBack description missing",
                TunerE2eHarness.waitDesc(
                    TunerE2eHarness.str(R.string.shape_page_description, initialPage + 1, guitarVoicings.size),
                ),
            )

            // Swipe ChordShapesPager to next voicing and back.
            val swipeToRight = initialPage == guitarVoicings.lastIndex
            val nextPage = if (swipeToRight) initialPage - 1 else initialPage + 1
            val beforeSwipe = checkNotNull(TunerE2eHarness.waitDesc(diagramDesc))
            TunerE2eHarness.swipeHorizontal(beforeSwipe.visibleBounds, leftToRight = swipeToRight)
            val nextCounter = TunerE2eHarness.str(R.string.shape_page, nextPage + 1, guitarVoicings.size)
            assertNotNull("Pager did not advance to '$nextCounter'", TunerE2eHarness.waitText(nextCounter))

            val afterSwipe = checkNotNull(TunerE2eHarness.waitDesc(diagramDesc))
            TunerE2eHarness.swipeHorizontal(afterSwipe.visibleBounds, leftToRight = !swipeToRight)
            assertNotNull("Pager did not return to '$initialCounter'", TunerE2eHarness.waitText(initialCounter))

            // Switch instrument to Ukulele via InstrumentMenu and verify ukulele fret diagram.
            val guitarMenuDesc =
                TunerE2eHarness.str(
                    R.string.instrument_selector_description,
                    TunerE2eHarness.str(R.string.instrument_guitar),
                )
            val ukuleleMenuDesc =
                TunerE2eHarness.str(
                    R.string.instrument_selector_description,
                    TunerE2eHarness.str(R.string.instrument_ukulele),
                )
            TunerE2eHarness.clickDesc(guitarMenuDesc)
            TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.instrument_ukulele))
            assertNotNull("Ukulele selector missing", TunerE2eHarness.waitDesc(ukuleleMenuDesc))
            val ukeStateDesc = TunerE2eHarness.waitStateDescriptionForContentDescription(diagramDesc)
            assertNotNull("Ukulele fret diagram missing stateDescription", ukeStateDesc)
            assertTrue("Ukulele diagram should reference C string: $ukeStateDesc", ukeStateDesc!!.contains("C "))

            // Empty shapes state ("No shapes for this instrument").
            setState(
                uiState,
                uiState.value.copy(
                    instrument = guitar,
                    chord = ChordUiState(reading = cReading, voicings = emptyList()),
                ),
            )
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.shapes_heading)))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.shapes_none)))
        }
    }

    @Test
    fun chordScreen_pianoKeyboard_ambiguousToggle_uncertainSettlingUnsureAndRetry() {
        val catalog = TunerE2eHarness.loadCatalog()
        val guitar = TunerE2eHarness.guitar(catalog)
        val piano = TunerE2eHarness.piano(catalog)
        val am7 = ChordName(9, ChordQuality.MINOR_SEVENTH)
        val c6 = ChordName(0, ChordQuality.SIXTH)
        val am7Voicings = VoicingGenerator.generate(guitar, am7)
        val c6Voicings = VoicingGenerator.generate(guitar, c6)

        val cMajorReading = confidentReading(ChordLabel.Chord(ChordName(0, ChordQuality.MAJOR)))
        val retryClicks = AtomicInteger(0)
        val uiState =
            mutableStateOf(
                TunerUiState(
                    instrument = piano,
                    instruments = catalog.instruments,
                    listening = true,
                    chord = ChordUiState(reading = cMajorReading),
                ),
            )

        TunerE2eHarness.withComposeHost(
            content = {
                ChordScreen(
                    state = uiState.value,
                    onRetry = {
                        retryClicks.incrementAndGet()
                        uiState.value = uiState.value.copy(listening = true, failure = null)
                    },
                    onSelectInstrument = { id ->
                        uiState.value = uiState.value.copy(instrument = catalog.byId(id))
                    },
                )
            },
        ) {
            // 1. Piano confident chord shows PianoKeyboard with exact stateDescription and no fret shapes.
            val pianoDesc = TunerE2eHarness.str(R.string.piano_description)
            assertNotNull(TunerE2eHarness.waitText("C"))
            assertNotNull(TunerE2eHarness.waitDesc(pianoDesc))
            assertEquals("C4, E4, G4", TunerE2eHarness.waitStateDescriptionForContentDescription(pianoDesc))
            assertNull(
                "Piano must not show fret shapes heading",
                TunerE2eHarness.waitText(
                    TunerE2eHarness.str(R.string.shapes_heading),
                    TunerE2eHarness.ABSENCE_TIMEOUT_MS,
                ),
            )

            // 2. Ambiguous chord (Am7 / C6) on Piano shows alternate text but hides shape toggle.
            val ambiguousNotes =
                listOf(
                    DetectedNote(57, 1.0),
                    DetectedNote(60, 0.9),
                    DetectedNote(64, 0.8),
                    DetectedNote(67, 0.8),
                )
            val ambiguousReading =
                ChordReading(
                    notes = ambiguousNotes,
                    bass = null,
                    bassConfidence = 0f,
                    label = ChordLabel.Ambiguous(am7, c6),
                    alternates = emptyList(),
                    confidence = 0.85f,
                    tier = ChordTier.CONFIRMED,
                    presentation = ChordPresentation.AMBIGUOUS,
                )
            setState(uiState, uiState.value.copy(instrument = piano, chord = ChordUiState(reading = ambiguousReading)))
            assertNotNull(TunerE2eHarness.waitText("Am7"))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.chord_alternate, "C6")))
            assertNull(
                "Piano must not offer fret shape toggle button",
                TunerE2eHarness.waitText(
                    TunerE2eHarness.str(R.string.chord_show_other, "C6"),
                    TunerE2eHarness.ABSENCE_TIMEOUT_MS,
                ),
            )

            // 3. Ambiguous chord on Guitar offers toggle button swapping headline, alternate, and voicings.
            setState(
                uiState,
                uiState.value.copy(
                    instrument = guitar,
                    chord =
                        ChordUiState(
                            reading = ambiguousReading,
                            voicings = am7Voicings,
                            alternateVoicings = c6Voicings,
                        ),
                ),
            )
            assertNotNull(TunerE2eHarness.waitText("Am7"))
            TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.chord_show_other, "C6"))
            assertNotNull("headline did not toggle to C6", TunerE2eHarness.waitText("C6"))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.chord_alternate, "Am7")))
            TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.chord_show_other, "Am7"))
            assertNotNull("headline did not toggle back to Am7", TunerE2eHarness.waitText("Am7"))

            // 4. Uncertain + Provisional (settling) chord displays both caveats.
            val uncertainSettling =
                confidentReading(
                    label = ChordLabel.Chord(ChordName(0, ChordQuality.MAJOR)),
                    presentation = ChordPresentation.UNCERTAIN,
                    tier = ChordTier.PROVISIONAL,
                )
            setState(uiState, uiState.value.copy(chord = ChordUiState(reading = uncertainSettling)))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.confidence_low)))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.confidence_settling)))

            // 5. Unsure (NOTES_ONLY) chord withholds name while preserving detected notes.
            val unsure = confidentReading(label = ChordLabel.Unnamed, presentation = ChordPresentation.NOTES_ONLY)
            setState(uiState, uiState.value.copy(chord = ChordUiState(reading = unsure)))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.chord_unsure)))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.notes_detected)))

            // 6. Single-note and Interval labels.
            val singleNote = confidentReading(ChordLabel.SingleNote(60))
            setState(uiState, uiState.value.copy(chord = ChordUiState(reading = singleNote)))
            assertNotNull(TunerE2eHarness.waitText("C4"))

            val fifth = confidentReading(ChordLabel.Interval(7, 60))
            setState(uiState, uiState.value.copy(chord = ChordUiState(reading = fifth)))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.interval_perfect_fifth)))

            // 7. Capture error + Retry and Not listening states.
            val failedState =
                TunerUiState(
                    instrument = guitar,
                    instruments = catalog.instruments,
                    listening = false,
                    failure = CaptureFailure.UNAVAILABLE,
                )
            setState(uiState, failedState)
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.capture_unavailable)))
            TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.retry))
            assertEquals(1, retryClicks.get())
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.chord_prompt)))

            setState(uiState, failedState.copy(failure = null))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.not_listening)))
        }
    }

    @Test
    fun pianoKeyboardEmptyState_andLandscapeChordLayout_renderCleanly() {
        val catalog = TunerE2eHarness.loadCatalog()
        val guitar = TunerE2eHarness.guitar(catalog)
        val cMajor = ChordName(0, ChordQuality.MAJOR)
        val cVoicings = VoicingGenerator.generate(guitar, cMajor)

        TunerE2eHarness.withComposeHost(
            content = { PianoKeyboard(notes = emptyList()) },
        ) {
            val pianoDesc = TunerE2eHarness.str(R.string.piano_description)
            assertNotNull(TunerE2eHarness.waitDesc(pianoDesc))
            assertEquals(
                TunerE2eHarness.str(R.string.piano_notes_none),
                TunerE2eHarness.waitStateDescriptionForContentDescription(pianoDesc),
            )
        }

        TunerE2eHarness.device.setOrientationLeft()
        SystemClock.sleep(600L)

        TunerE2eHarness.withComposeHost(
            content = {
                ChordScreen(
                    state =
                        TunerUiState(
                            instrument = guitar,
                            instruments = catalog.instruments,
                            listening = true,
                            chord =
                                ChordUiState(
                                    reading = confidentReading(ChordLabel.Chord(cMajor)),
                                    voicings = cVoicings,
                                ),
                        ),
                    onSelectInstrument = {},
                )
            },
        ) {
            assertNotNull(TunerE2eHarness.waitText("C"))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.notes_detected)))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.shapes_heading)))
            assertNotNull(TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.diagram_description)))
        }
    }

    private fun setState(
        holder: MutableState<TunerUiState>,
        next: TunerUiState,
    ) {
        TunerE2eHarness.instrumentation.runOnMainSync {
            holder.value = next
        }
    }

    private fun confidentReading(
        label: ChordLabel,
        presentation: ChordPresentation = ChordPresentation.CONFIDENT,
        tier: ChordTier = ChordTier.CONFIRMED,
    ): ChordReading =
        ChordReading(
            notes = listOf(DetectedNote(60, 1.0), DetectedNote(64, 0.9), DetectedNote(67, 0.8)),
            bass = 48,
            bassConfidence = 0.9f,
            label = label,
            alternates = emptyList(),
            confidence = 0.95f,
            tier = tier,
            presentation = presentation,
        )
}
