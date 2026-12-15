package com.vayunmathur.tuner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconGrid
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.PagerTab
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.TabStyle
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.ui.Text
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

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translation-context screenshot previews (`group = "translate"`) covering every non-store UI
 * state and string in `:tuner` so `metadata_data/photos/tuner/strings.json` gives translators
 * exact red-box bounding rects for all strings.
 */
class TranslatePreviews {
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
            isDefaultForFamily = true,
        )

    private val ukulele =
        Instrument(
            id = "ukulele-gcea",
            familyId = "ukulele",
            kind = InstrumentKind.FRETTED,
            strings =
                listOf(
                    StringSpec(67, "G"),
                    StringSpec(60, "C"),
                    StringSpec(64, "E"),
                    StringSpec(69, "A"),
                ),
            fretCount = 15,
            analysis = AnalysisRange(230.0, 1800.0),
            reentrant = true,
            isDefaultForFamily = true,
        )

    private val piano =
        Instrument(
            id = "piano",
            familyId = "piano",
            kind = InstrumentKind.KEYBOARD,
            keyboard = KeyboardSpec(21, 108),
            analysis = AnalysisRange(27.0, 4200.0),
            capoSupported = false,
            isDefaultForFamily = true,
        )

    private val allInstruments = listOf(guitar, ukulele, piano)

    @PreviewTest
    @Preview(name = "90-note-listening", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90NoteListening() {
        TranslateChrome(selectedTab = 0) {
            NoteScreen(
                state =
                    TunerUiState(
                        instrument = guitar,
                        instruments = allInstruments,
                        listening = true,
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-note-not-listening", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91NoteNotListening() {
        TranslateChrome(selectedTab = 0) {
            NoteScreen(
                state =
                    TunerUiState(
                        instrument = guitar,
                        instruments = allInstruments,
                        listening = false,
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-note-capture-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92NoteCaptureError() {
        TranslateChrome(selectedTab = 0) {
            Box(Modifier.fillMaxSize()) {
                NoteScreen(
                    state =
                        TunerUiState(
                            instrument = guitar,
                            instruments = allInstruments,
                            listening = false,
                            failure = CaptureFailure.NO_PERMISSION,
                        ),
                    onRetry = {},
                )
                Snackbar(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
                ) {
                    Text(stringResource(R.string.permission_title))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-note-held", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93NoteHeld() {
        TranslateChrome(selectedTab = 0) {
            NoteScreen(
                state =
                    TunerUiState(
                        instrument = guitar,
                        instruments = allInstruments,
                        listening = true,
                        note =
                            NoteUiState(
                                readout =
                                    NoteReadout(
                                        midi = 50,
                                        letter = "D",
                                        octave = 3,
                                        frequencyHz = 146.5,
                                        cents = -3.4,
                                        band = TuningBand.CLOSE,
                                        stale = true,
                                    ),
                            ),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-chord-prompt", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94ChordPrompt() {
        TranslateChrome(selectedTab = 1) {
            ChordScreen(
                state =
                    TunerUiState(
                        instrument = piano,
                        instruments = allInstruments,
                        listening = true,
                    ),
                onSelectInstrument = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-chord-unsure-piano", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95ChordUnsurePiano() {
        TranslateChrome(selectedTab = 1) {
            ChordScreen(
                state =
                    TunerUiState(
                        instrument = piano,
                        instruments = allInstruments,
                        listening = true,
                        chord =
                            ChordUiState(
                                reading =
                                    ChordReading(
                                        notes =
                                            listOf(
                                                DetectedNote(midi = 60, salience = 0.85),
                                                DetectedNote(midi = 61, salience = 0.7),
                                                DetectedNote(midi = 66, salience = 0.65),
                                            ),
                                        bass = 60,
                                        bassConfidence = 0.6f,
                                        label = ChordLabel.Unnamed,
                                        alternates = emptyList(),
                                        confidence = 0.3f,
                                        tier = ChordTier.CONFIRMED,
                                        presentation = ChordPresentation.NOTES_ONLY,
                                    ),
                            ),
                    ),
                onSelectInstrument = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-chord-ambiguous-ukulele", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96ChordAmbiguousUkulele() {
        TranslateChrome(selectedTab = 1) {
            ChordScreen(
                state =
                    TunerUiState(
                        instrument = ukulele,
                        instruments = allInstruments,
                        listening = true,
                        chord =
                            ChordUiState(
                                reading =
                                    ChordReading(
                                        notes =
                                            listOf(
                                                DetectedNote(midi = 60, salience = 0.9),
                                                DetectedNote(midi = 64, salience = 0.85),
                                                DetectedNote(midi = 67, salience = 0.8),
                                                DetectedNote(midi = 69, salience = 0.78),
                                            ),
                                        bass = null,
                                        bassConfidence = 0f,
                                        label =
                                            ChordLabel.Ambiguous(
                                                primary = ChordName(root = 0, quality = ChordQuality.SIXTH),
                                                secondary = ChordName(root = 9, quality = ChordQuality.MINOR_SEVENTH),
                                            ),
                                        alternates = emptyList(),
                                        confidence = 0.88f,
                                        tier = ChordTier.CONFIRMED,
                                        presentation = ChordPresentation.AMBIGUOUS,
                                    ),
                                voicings =
                                    listOf(
                                        Voicing(
                                            frets = listOf(0, 0, 0, 0),
                                            barreFret = null,
                                            fingerCount = 0,
                                            soundingMidi = listOf(60, 64, 67, 69),
                                            cost = 0.0,
                                            isPrimary = true,
                                        ),
                                        Voicing(
                                            frets = listOf(2, 0, 3, 3),
                                            barreFret = null,
                                            fingerCount = 3,
                                            soundingMidi = listOf(60, 67, 69, 72),
                                            cost = 2.5,
                                            isPrimary = false,
                                        ),
                                    ),
                            ),
                    ),
                onSelectInstrument = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-chord-uncertain-settling", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97ChordUncertainSettling() {
        TranslateChrome(selectedTab = 1) {
            ChordScreen(
                state =
                    TunerUiState(
                        instrument = ukulele,
                        instruments = allInstruments,
                        listening = true,
                        chord =
                            ChordUiState(
                                reading =
                                    ChordReading(
                                        notes =
                                            listOf(
                                                DetectedNote(midi = 61, salience = 0.8),
                                                DetectedNote(midi = 64, salience = 0.72),
                                                DetectedNote(midi = 67, salience = 0.68),
                                            ),
                                        bass = 61,
                                        bassConfidence = 0.45f,
                                        label = ChordLabel.Chord(ChordName(root = 1, quality = ChordQuality.DIMINISHED_SEVENTH)),
                                        alternates = emptyList(),
                                        confidence = 0.56f,
                                        tier = ChordTier.PROVISIONAL,
                                        presentation = ChordPresentation.UNCERTAIN,
                                    ),
                                voicings = emptyList(),
                            ),
                    ),
                onSelectInstrument = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-diagram-accessibility", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98DiagramAccessibility() {
        val cMajor =
            Voicing(
                frets = listOf(-1, 3, 2, 0, 1, 0),
                barreFret = null,
                fingerCount = 3,
                soundingMidi = listOf(48, 52, 55, 60, 64),
                cost = 0.0,
                isPrimary = true,
            )
        TranslateChrome(selectedTab = 1) {
            AppScaffold(title = stringResource(R.string.tab_chord)) { padding ->
                val mutedDesc = stringResource(R.string.fret_muted, "E")
                val frettedDesc = stringResource(R.string.fret_number, "A", 3)
                val openDesc = stringResource(R.string.fret_open, "G")
                val emptyPianoDesc = stringResource(R.string.piano_notes_none)
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(padding)
                            .padding(Spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(Spacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Card(Modifier.fillMaxWidth()) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(Spacing.lg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .widthIn(max = 320.dp)
                                        .fillMaxWidth()
                                        .height(180.dp),
                            ) {
                                FretDiagram(guitar, cMajor)
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 24.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .semantics { contentDescription = mutedDesc },
                                    )
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .semantics { contentDescription = frettedDesc },
                                    )
                                    Box(Modifier.weight(1f).fillMaxHeight())
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .semantics { contentDescription = openDesc },
                                    )
                                    Box(Modifier.weight(1f).fillMaxHeight())
                                    Box(Modifier.weight(1f).fillMaxHeight())
                                }
                            }
                        }
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(Spacing.lg)
                                    .semantics { contentDescription = emptyPianoDesc },
                        ) {
                            PianoKeyboard(notes = emptyList())
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-interval-unison", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aIntervalUnison() {
        IntervalChordPreview(semitones = 0, secondMidi = 72)
    }

    @PreviewTest
    @Preview(name = "99b-interval-minor-second", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bIntervalMinorSecond() {
        IntervalChordPreview(semitones = 1, secondMidi = 61)
    }

    @PreviewTest
    @Preview(name = "99c-interval-major-second", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cIntervalMajorSecond() {
        IntervalChordPreview(semitones = 2, secondMidi = 62)
    }

    @PreviewTest
    @Preview(name = "99d-interval-minor-third", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dIntervalMinorThird() {
        IntervalChordPreview(semitones = 3, secondMidi = 63)
    }

    @PreviewTest
    @Preview(name = "99e-interval-major-third", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99eIntervalMajorThird() {
        IntervalChordPreview(semitones = 4, secondMidi = 64)
    }

    @PreviewTest
    @Preview(name = "99f-interval-perfect-fourth", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99fIntervalPerfectFourth() {
        IntervalChordPreview(semitones = 5, secondMidi = 65)
    }

    @PreviewTest
    @Preview(name = "99g-interval-tritone", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99gIntervalTritone() {
        IntervalChordPreview(semitones = 6, secondMidi = 66)
    }

    @PreviewTest
    @Preview(name = "99h-interval-perfect-fifth", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99hIntervalPerfectFifth() {
        IntervalChordPreview(semitones = 7, secondMidi = 67)
    }

    @PreviewTest
    @Preview(name = "99i-interval-minor-sixth", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99iIntervalMinorSixth() {
        IntervalChordPreview(semitones = 8, secondMidi = 68)
    }

    @PreviewTest
    @Preview(name = "99j-interval-major-sixth", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99jIntervalMajorSixth() {
        IntervalChordPreview(semitones = 9, secondMidi = 69)
    }

    @PreviewTest
    @Preview(name = "99k-interval-minor-seventh", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99kIntervalMinorSeventh() {
        IntervalChordPreview(semitones = 10, secondMidi = 70)
    }

    @PreviewTest
    @Preview(name = "99l-interval-major-seventh", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99lIntervalMajorSeventh() {
        IntervalChordPreview(semitones = 11, secondMidi = 71)
    }

    @Composable
    private fun IntervalChordPreview(
        semitones: Int,
        secondMidi: Int,
    ) {
        TranslateChrome(selectedTab = 1) {
            ChordScreen(
                state =
                    TunerUiState(
                        instrument = piano,
                        instruments = allInstruments,
                        listening = true,
                        chord =
                            ChordUiState(
                                reading =
                                    ChordReading(
                                        notes =
                                            listOf(
                                                DetectedNote(midi = 60, salience = 0.92),
                                                DetectedNote(midi = secondMidi, salience = 0.84),
                                            ),
                                        bass = 60,
                                        bassConfidence = 0.9f,
                                        label = ChordLabel.Interval(semitones = semitones, lowMidi = 60),
                                        alternates = emptyList(),
                                        confidence = 0.9f,
                                        tier = ChordTier.CONFIRMED,
                                        presentation = ChordPresentation.CONFIDENT,
                                    ),
                            ),
                    ),
                onSelectInstrument = {},
            )
        }
    }

    @Composable
    private fun TranslateChrome(
        selectedTab: Int,
        content: @Composable () -> Unit,
    ) {
        DynamicTheme(darkTheme = true) {
            val tabs =
                listOf(
                    PagerTab(stringResource(R.string.tab_note), { IconMusicNote() }) {
                        if (selectedTab == 0) content() else Box(Modifier.fillMaxSize())
                    },
                    PagerTab(stringResource(R.string.tab_chord), { IconGrid() }) {
                        if (selectedTab == 1) content() else Box(Modifier.fillMaxSize())
                    },
                )
            TabbedPagerScaffold(
                tabs = tabs,
                pagerState = rememberPagerState(initialPage = selectedTab, pageCount = { tabs.size }),
                tabStyle = TabStyle.BottomNav,
            )
        }
    }
}
