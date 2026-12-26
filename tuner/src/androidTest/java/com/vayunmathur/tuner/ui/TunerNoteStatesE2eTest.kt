package com.vayunmathur.tuner.ui

import android.os.SystemClock
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.domain.TuningBand
import com.vayunmathur.tuner.platform.CaptureFailure
import com.vayunmathur.tuner.platform.NoteReadout
import com.vayunmathur.tuner.platform.NoteUiState
import com.vayunmathur.tuner.platform.TunerUiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic on-device instrumented UI tests for `NoteScreen` and `TuningMeter`:
 * covers not-listening, listening, capture error + Retry recovery, live in-tune (A4 = 440.0 Hz),
 * sharp, flat, held/decaying (`stale = true`), and landscape wide layout without live mic audio.
 */
@RunWith(AndroidJUnit4::class)
class TunerNoteStatesE2eTest {
    @After
    fun restoreOrientation() {
        runCatching {
            TunerE2eHarness.device.setOrientationNatural()
            TunerE2eHarness.device.unfreezeRotation()
        }
    }

    @Test
    fun noteScreen_allCaptureAndTuningStates_inTuneSharpFlatHeldAndRetry() {
        val catalog = TunerE2eHarness.loadCatalog()
        val guitar = TunerE2eHarness.guitar(catalog)
        val baseState = TunerUiState(instrument = guitar, instruments = catalog.instruments)
        val uiState = mutableStateOf(baseState)
        val retryClicks = AtomicInteger(0)

        TunerE2eHarness.withComposeHost(
            content = {
                NoteScreen(
                    state = uiState.value,
                    onRetry = {
                        retryClicks.incrementAndGet()
                        uiState.value = uiState.value.copy(listening = true, failure = null)
                    },
                )
            },
        ) {
            // 1. Not listening (idle).
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.tab_note)))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.not_listening)))
            assertNotNull(TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.note_none)))
            assertNotNull(TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.meter_description_idle)))

            // 2. Listening (idle).
            setState(uiState, baseState.copy(listening = true))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.listening)))
            assertNotNull(TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.meter_description_idle)))

            // 3. Capture unavailable + Retry button recovers to Listening.
            setState(uiState, baseState.copy(listening = false, failure = CaptureFailure.UNAVAILABLE))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.capture_unavailable)))
            TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.retry))
            assertEquals(1, retryClicks.get())
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.listening)))

            // 4. Live in-tune A4 (440.0 Hz concert pitch).
            setState(
                uiState,
                baseState.copy(
                    listening = true,
                    note = NoteUiState(NoteReadout(69, "A", 4, 440.0, 0.2, TuningBand.IN_TUNE)),
                ),
            )
            assertNotNull(TunerE2eHarness.waitText("A4"))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.in_tune)))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.frequency_value, "440.0")))
            assertNotNull(TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.meter_description_in_tune)))

            // 5. Live sharp E4 (+10.0 cents).
            setState(
                uiState,
                baseState.copy(
                    listening = true,
                    note = NoteUiState(NoteReadout(64, "E", 4, 331.5, 10.0, TuningBand.OUT)),
                ),
            )
            assertNotNull(TunerE2eHarness.waitText("E4"))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.cents_value, "+10.0")))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.frequency_value, "331.5")))
            assertNotNull(TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.meter_description_sharp, "10.0")))

            // 6. Live flat G3 (-8.9 cents).
            setState(
                uiState,
                baseState.copy(
                    listening = true,
                    note = NoteUiState(NoteReadout(55, "G", 3, 195.0, -8.9, TuningBand.CLOSE)),
                ),
            )
            assertNotNull(TunerE2eHarness.waitText("G3"))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.cents_value, "-8.9")))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.frequency_value, "195.0")))
            assertNotNull(TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.meter_description_flat, "8.9")))

            // 7. Held / decaying reading (stale = true replaces both In tune and signed cents).
            setState(
                uiState,
                baseState.copy(
                    listening = true,
                    note = NoteUiState(NoteReadout(69, "A", 4, 440.0, -3.4, TuningBand.CLOSE, stale = true)),
                ),
            )
            assertNotNull(TunerE2eHarness.waitText("A4"))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.reading_held)))
            assertNotNull(TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.meter_description_held, "-3.4")))
            assertNull(
                "stale reading must not display live In tune verdict",
                TunerE2eHarness.waitText(
                    TunerE2eHarness.str(R.string.in_tune),
                    TunerE2eHarness.ABSENCE_TIMEOUT_MS,
                ),
            )
        }
    }

    @Test
    fun noteScreen_landscapeWideLayout_rendersReadoutAndMeter() {
        val catalog = TunerE2eHarness.loadCatalog()
        val guitar = TunerE2eHarness.guitar(catalog)

        TunerE2eHarness.device.setOrientationLeft()
        SystemClock.sleep(600L)

        TunerE2eHarness.withComposeHost(
            content = {
                NoteScreen(
                    state =
                        TunerUiState(
                            instrument = guitar,
                            instruments = catalog.instruments,
                            listening = true,
                            note = NoteUiState(NoteReadout(69, "A", 4, 440.0, 0.1, TuningBand.IN_TUNE)),
                        ),
                )
            },
        ) {
            assertNotNull(TunerE2eHarness.waitText("A4"))
            assertNotNull(TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.in_tune)))
            assertNotNull(TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.meter_description_in_tune)))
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
}
