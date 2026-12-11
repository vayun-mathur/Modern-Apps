package com.vayunmathur.tuner.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.data.AnalysisRange
import com.vayunmathur.tuner.data.Instrument
import com.vayunmathur.tuner.data.InstrumentCatalog
import com.vayunmathur.tuner.data.InstrumentKind
import com.vayunmathur.tuner.data.StringSpec
import com.vayunmathur.tuner.data.TunerPrefs
import com.vayunmathur.tuner.domain.CentsSmoother
import com.vayunmathur.tuner.domain.ChordDetector
import com.vayunmathur.tuner.domain.ChordDisplay
import com.vayunmathur.tuner.domain.ChordLabel
import com.vayunmathur.tuner.domain.ChordName
import com.vayunmathur.tuner.domain.ChordPresenter
import com.vayunmathur.tuner.domain.ChordTier
import com.vayunmathur.tuner.domain.DEFAULT_A4_HZ
import com.vayunmathur.tuner.domain.PitchAnalyzer
import com.vayunmathur.tuner.domain.PitchFrame
import com.vayunmathur.tuner.domain.PitchReference
import com.vayunmathur.tuner.domain.PresentationHold
import com.vayunmathur.tuner.domain.VoicingGenerator
import com.vayunmathur.tuner.domain.YinPhaseSlopeAnalyzer
import com.vayunmathur.tuner.domain.bandFor
import com.vayunmathur.tuner.domain.spell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import com.vayunmathur.library.log.Log as MaLog

/**
 * Owns the microphone, the pitch analyser and the state the Note and Chord tabs render.
 *
 * Capture is implicit: the tuner listens whenever it is on screen, because there is nothing else
 * for it to be doing. The intent still outlives the microphone - leaving the foreground releases
 * the device (a tuner has no business holding a microphone open in the background) while
 * remembering that the tabs are still up, and coming back reopens it. Without that resume the
 * microphone would die on every interruption and never come back, since nothing but the first
 * composition would ask for it again.
 *
 * Both tabs share one microphone and one coroutine. The chord pipeline is an order of magnitude
 * more expensive than the pitch one - a five-octave CQT against a 128 ms window - so it runs
 * once every [CHORD_EVERY] pitch hops rather than on every frame. All DSP state is confined behind
 * [dspMutex] on [Dispatchers.Default] so UI lifecycle hooks never block the main thread.
 */
class TunerViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val prefs = TunerPrefs(application, viewModelScope)
    private val capture = AudioCapture(application)
    private val pitch: PitchAnalyzer = YinPhaseSlopeAnalyzer(AudioCapture.SAMPLE_RATE.toDouble())
    private val smoother = CentsSmoother()
    private val chord = ChordDetector(AudioCapture.SAMPLE_RATE.toDouble())

    private val noteBuffer = DoubleArray(pitch.requiredSamples)
    private val chordBuffer = DoubleArray(chord.requiredSamples)

    /**
     * Concert pitch, fixed. The reference is deliberately not user-selectable: see
     * [DEFAULT_A4_HZ]. [PitchReference] still takes it as a parameter, so restoring a picker
     * later is a UI change rather than a rework of the analysis.
     */
    private val reference = PitchReference(DEFAULT_A4_HZ)

    private var captureJob: Job? = null

    /**
     * Whether the tuner is meant to be listening, as opposed to whether the microphone happens to
     * be open right now. Survives the foreground/background cycle so [onForeground] knows whether
     * to reopen; [state]`.listening` tracks the device instead.
     */
    private var wantsCapture = false

    /** Tracks whether the user explicitly picked an instrument before cold-start hydration finished. */
    private var userSelectedInstrument = false

    /** Monotonic epoch incremented on main-thread resets so DSP work resets lazily off-main. */
    private val dspGeneration = AtomicInteger(0)

    /** Guards all mutable DSP state exclusively on [Dispatchers.Default]. */
    private val dspMutex = Mutex()
    private var appliedGeneration = -1
    private var appliedInstrument: Instrument? = null
    private var hopsSinceChord = 0
    private var chordFrames = 0

    /** Owns the display hysteresis and the hold-and-decay. See [ChordPresenter]. */
    private val presenter = ChordPresenter()

    /** The Note tab's half of the same mechanism, without the hysteresis (TUNER_SPEC I.7). */
    private val noteHold = PresentationHold<NoteReadout>(NOTE_HOLD_FRAMES)

    var state by mutableStateOf(initialState())
        private set

    init {
        viewModelScope.launch {
            val validIds = state.instruments.map { it.id }.toSet()
            val savedId = prefs.loadInstrumentIdAwait(validIds, state.instruments.first().id)
            if (!userSelectedInstrument && savedId != state.instrument.id) {
                applyInstrumentSelection(savedId)
            }
        }
    }

    private fun initialState(): TunerUiState {
        // This runs during ViewModel construction, so a missing/corrupt bundled asset (or one
        // decoding to an empty catalogue, whose first() below would throw) must not crash every
        // launch. Fall back to a built-in guitar so the tuner still opens.
        val catalog = loadCatalog()
        val validIds = catalog.instruments.map { it.id }.toSet()
        val defaultId = catalog.instruments.first().id
        val savedId = prefs.loadInstrumentIdSnapshot(validIds, defaultId)
        val instrument = catalog.byId(savedId)
        return TunerUiState(
            instrument = instrument,
            instruments = catalog.instruments,
        )
    }

    private fun loadCatalog(): InstrumentCatalog {
        val text =
            try {
                getApplication<Application>()
                    .assets
                    .open(ASSET)
                    .bufferedReader()
                    .use { it.readText() }
            } catch (expected: IOException) {
                MaLog.error(TAG, "Failed to read $ASSET; using built-in fallback", expected)
                return FALLBACK_CATALOG
            }
        return InstrumentCatalog.parseOrNull(text) ?: run {
            MaLog.error(TAG, "Failed to parse $ASSET; using built-in fallback")
            FALLBACK_CATALOG
        }
    }

    /**
     * The tuner came on screen, after the microphone permission was granted. Called from the
     * composition rather than the activity so it lands on the far side of the permission gate.
     */
    fun start() {
        wantsCapture = true
        openCapture()
    }

    /** The tuner left the screen for good. Releases the microphone and stays released. */
    fun stop() {
        wantsCapture = false
        closeCapture()
    }

    /**
     * The app came back to the foreground. Reopens the microphone only if the tuner was on screen
     * when the app left, so returning from a notification costs the user nothing - and a capture
     * that failed is not silently retried behind their back.
     */
    fun onForeground() {
        if (wantsCapture) openCapture()
    }

    /**
     * The app left the foreground. Releases the microphone but remembers the intent, so
     * [onForeground] can restore it.
     */
    fun onBackground() = closeCapture()

    override fun onCleared() {
        stop()
        super.onCleared()
    }

    /** Idempotent, so a tab switch or a spurious resume does not reopen the microphone. */
    private fun openCapture() {
        if (captureJob?.isActive == true) return
        dspGeneration.incrementAndGet()
        // Flipped before the first frame arrives so a capture that never produces audio still
        // looks different from one that was never asked for. The failure branch below puts it
        // back.
        state = state.copy(listening = true, failure = null)
        captureJob =
            viewModelScope.launch {
                try {
                    capture.frames(NOTE_HOP).conflate().collect { result ->
                        val failure = result.exceptionOrNull()
                        if (failure is CaptureException) {
                            reportCaptureFailure(failure.failure, failure)
                            return@collect
                        }
                        val instrumentSnapshot = state.instrument
                        val generationSnapshot = dspGeneration.get()
                        val (noteUpdate, chordUpdate) =
                            withContext(Dispatchers.Default) {
                                dspMutex.withLock {
                                    syncDspStateLocked(generationSnapshot, instrumentSnapshot)
                                    val n = analyseNoteLocked()
                                    val c =
                                        if (++hopsSinceChord >= CHORD_EVERY) {
                                            hopsSinceChord = 0
                                            analyseChordLocked(instrumentSnapshot)
                                        } else {
                                            null
                                        }
                                    n to c
                                }
                            }
                        if (dspGeneration.get() == generationSnapshot && state.instrument == instrumentSnapshot) {
                            var next = state
                            if (noteUpdate !=
                                null
                            ) {
                                next = next.copy(note = next.note.copy(readout = noteUpdate.readout))
                            }
                            if (chordUpdate != null) next = next.copy(chord = chordUpdate)
                            if (next !== state) state = next
                        }
                    }
                    if (state.listening && state.failure == null) {
                        state = state.copy(listening = false)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    reportCaptureFailure(CaptureFailure.UNAVAILABLE, expected)
                }
            }
    }

    private fun reportCaptureFailure(
        failure: CaptureFailure,
        cause: Throwable,
    ) {
        MaLog.error(TAG, "Audio capture failed: $failure", cause)
        // A failure is the user's problem to act on, so it must not be silently retried on the
        // next resume.
        wantsCapture = false
        state = state.copy(listening = false, failure = failure)
        val messageRes =
            if (failure == CaptureFailure.NO_PERMISSION) {
                R.string.permission_title
            } else {
                R.string.capture_unavailable
            }
        AppMessages.show(getApplication<Application>().getString(messageRes))
    }

    private fun closeCapture() {
        dspGeneration.incrementAndGet()
        captureJob?.cancel()
        captureJob = null
        state =
            state.copy(
                listening = false,
                note = state.note.copy(readout = null),
                chord = ChordUiState(),
            )
    }

    /** Selects an instrument, which changes the analysis range and the diagram that is drawn. */
    fun selectInstrument(id: String) {
        val instrument = state.instruments.firstOrNull { it.id == id } ?: return
        userSelectedInstrument = true
        applyInstrumentSelection(instrument.id)
        prefs.saveInstrumentId(instrument.id)
    }

    private fun applyInstrumentSelection(id: String) {
        val instrument = state.instruments.firstOrNull { it.id == id } ?: return
        dspGeneration.incrementAndGet()
        state =
            state.copy(
                instrument = instrument,
                note = state.note.copy(readout = null),
                chord = ChordUiState(),
            )
    }

    private fun syncDspStateLocked(
        generation: Int,
        instrument: Instrument,
    ) {
        if (appliedGeneration != generation) {
            pitch.reset()
            smoother.reset()
            noteHold.reset()
            resetChord()
            appliedGeneration = generation
        }
        if (appliedInstrument != instrument) {
            chord.setInstrument(instrument)
            resetChord()
            appliedInstrument = instrument
        }
    }

    private data class NoteUpdate(
        val readout: NoteReadout?,
    )

    private fun analyseNoteLocked(): NoteUpdate? {
        if (!capture.copyLatest(noteBuffer)) return null
        val frame = pitch.analyse(noteBuffer, NOTE_MIN_HZ, NOTE_MAX_HZ)
        if (frame !is PitchFrame.Detected) {
            return holdOrClearNoteLocked()
        }
        val estimate = frame.estimate
        val midi = reference.nearestMidi(estimate.frequencyHz)
        val raw = reference.centsFrom(estimate.frequencyHz, midi)
        val smoothed = smoother.update(midi, raw, NOTE_HOP.toDouble() / AudioCapture.SAMPLE_RATE)
        val spelling = spell(midi)
        val readout =
            NoteReadout(
                midi = midi,
                letter = spelling.letter,
                octave = spelling.octave,
                frequencyHz = estimate.frequencyHz,
                cents = smoothed,
                band = bandFor(smoothed),
            )
        // Straight through, with no hysteresis: a genuine new note must never wait behind the
        // hold, or the player would be tuning against a note they have stopped playing.
        noteHold.present(readout)
        return NoteUpdate(readout)
    }

    /**
     * A frame with no detected pitch.
     *
     * The reading is kept for [NOTE_HOLD_FRAMES] and marked [NoteReadout.stale] rather than
     * cleared. Tuning is a loop of pluck, listen, turn the peg, pluck again - the note decays
     * below YIN's confidence during the part where the player is actually adjusting, which is
     * precisely when blanking the readout is least helpful. The smoother is deliberately left
     * alone while holding, so a re-pluck of the same string continues rather than restarts.
     */
    private fun holdOrClearNoteLocked(): NoteUpdate? {
        if (noteHold.idle()) {
            smoother.reset()
            return NoteUpdate(null)
        }
        val held = noteHold.current ?: return null
        return if (!held.stale) NoteUpdate(held.copy(stale = true)) else null
    }

    /**
     * One polyphonic frame.
     *
     * The reading is published even when it has no name - the note set is the measurement, and
     * §I.7 requires it to stay on screen in every state above "listening". Only the *name* is
     * withheld, and only the name is put through hysteresis.
     *
     * The detector is deliberately not reset while [ChordPresenter] is holding a reading.
     * Resetting zeroes [chordFrames], and with the dropouts a real strum produces the tier
     * never survived the [CONFIRM_FRAMES] frames needed to reach [ChordTier.CONFIRMED] -
     * measured at 3 frames in 966 on a real ukulele, which is why no bass note was ever
     * computed.
     */
    private fun analyseChordLocked(instrument: Instrument): ChordUiState? {
        if (!capture.copyLatest(chordBuffer)) return null
        val tier = if (chordFrames < CONFIRM_FRAMES) ChordTier.PROVISIONAL else ChordTier.CONFIRMED
        chordFrames++
        val fresh = chord.analyse(chordBuffer, tier, !instrument.reentrant)

        when (presenter.update(fresh)) {
            ChordDisplay.UNCHANGED -> return null
            ChordDisplay.CLEARED -> {
                resetChord()
                return ChordUiState()
            }
            ChordDisplay.UPDATED -> Unit
        }

        val fretted = instrument.kind == InstrumentKind.FRETTED
        val (primary, secondary) =
            when (val label = fresh.label) {
                is ChordLabel.Chord -> label.name to null
                is ChordLabel.Ambiguous -> label.primary to label.secondary
                else -> null to null
            }
        return ChordUiState(
            reading = fresh,
            voicings = shapesFor(instrument, fretted, primary),
            alternateVoicings = shapesFor(instrument, fretted, secondary),
        )
    }

    private fun shapesFor(
        instrument: Instrument,
        fretted: Boolean,
        name: ChordName?,
    ) = if (fretted && name != null) VoicingGenerator.generate(instrument, name) else emptyList()

    private fun resetChord() {
        chord.reset()
        presenter.reset()
        chordFrames = 0
        hopsSinceChord = 0
    }

    private companion object {
        const val TAG = "TunerViewModel"

        /** Built-in guitar used only when the bundled catalogue cannot be read. */
        val FALLBACK_CATALOG =
            InstrumentCatalog(
                listOf(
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
                    ),
                ),
            )

        const val ASSET = "instruments.json"

        /** 512 samples at 48 kHz - the fast band's hop, ~94 updates a second. */
        const val NOTE_HOP = 512

        /**
         * The YIN lag search bounds for the Note tab: A0 to C8, the piano compass.
         *
         * Deliberately not the selected instrument's `analysis` range. The Note tab reports the
         * nearest note to whatever it hears, so narrowing the search by a selection made on the
         * Chord tab would make the same played note detectable or not depending on a control the
         * reading has nothing to do with.
         */
        const val NOTE_MIN_HZ = 27.5
        const val NOTE_MAX_HZ = 4186.0

        /** 8 note hops = 4096 samples = ~85 ms between chord frames. */
        const val CHORD_EVERY = 8

        /**
         * Chord frames before the bottom octaves of the CQT hold a valid window. Until then the
         * reading is provisional and carries no bass, so no tier-B quality can be named.
         */
        const val CONFIRM_FRAMES = 8

        /**
         * How long the Note tab keeps a reading after detection stops: ~1.2 s.
         *
         * Sized to the gap in the tuning loop - pluck, hear it, turn the peg, pluck again -
         * rather than to the decay of the string, because the reading is wanted most during the
         * part where nothing is sounding.
         */
        const val NOTE_HOLD_MS = 1_200
        const val NOTE_HOLD_FRAMES = NOTE_HOLD_MS * AudioCapture.SAMPLE_RATE / 1_000 / NOTE_HOP
    }
}
