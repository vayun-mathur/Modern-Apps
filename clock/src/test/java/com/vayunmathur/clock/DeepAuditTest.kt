package com.vayunmathur.clock

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockPrefs
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.intents.ClockIntentContract
import com.vayunmathur.clock.intents.ValidatedClockIntent
import com.vayunmathur.clock.platform.AlarmActions
import com.vayunmathur.clock.platform.AlarmUiState
import com.vayunmathur.clock.platform.DualTimeBase
import com.vayunmathur.clock.ui.AlarmScreen
import com.vayunmathur.clock.ui.components.TimerKeypadContent
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavResultRegistry
import kotlinx.datetime.LocalTime
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression tests for the deep audit across IPC, prefs, corruption recovery, wide layouts, and a11y. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1000dp-h800dp")
class DeepAuditTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        WearClockStore.resetForTest()
    }

    @After
    fun tearDown() {
        WearClockStore.resetForTest()
    }

    @Test
    fun intentContractValidatesBoundsAndSanitizesLabels() {
        val longLabel = "A".repeat(300) + "\u0000\n\t"
        val alarmIntent =
            Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, 25)
                putExtra(AlarmClock.EXTRA_MINUTES, -5)
                putExtra(AlarmClock.EXTRA_MESSAGE, longLabel)
                putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, arrayListOf(0, 1, 2, 2, 7, 8, -3))
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
        val parsedAlarm =
            assertIs<ValidatedClockIntent.SetAlarm>(
                ClockIntentContract.parseMainIntent(alarmIntent),
            )
        assertNull(parsedAlarm.hour)
        assertNull(parsedAlarm.minutes)
        assertEquals(ClockIntentContract.MAX_LABEL_LENGTH, parsedAlarm.message?.length)
        assertEquals(listOf(1, 2, 7), parsedAlarm.days?.toList())

        val hugeTimerIntent =
            Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, Int.MAX_VALUE)
                putExtra(AlarmClock.EXTRA_MESSAGE, "  Tea\u0007  ")
            }
        val parsedTimer =
            assertIs<ValidatedClockIntent.SetTimer>(
                ClockIntentContract.parseMainIntent(hugeTimerIntent),
            )
        assertEquals(ClockIntentContract.MAX_TIMER_SECONDS, parsedTimer.lengthSeconds)
        assertEquals("Tea", parsedTimer.message)

        assertEquals(
            ValidatedClockIntent.ShowAlarms,
            ClockIntentContract.parseMainIntent(Intent(AlarmClock.ACTION_SHOW_ALARMS)),
        )
        assertNull(ClockIntentContract.parseMainIntent(Intent("com.example.UNRELATED")))
    }

    @Test
    fun clockPrefsSanitizesCorruptValuesToSafeDefaults() {
        assertEquals(ClockPrefs.DEFAULT_SNOOZE_MINUTES, ClockPrefs.sanitizeSnoozeMinutes(null))
        assertEquals(ClockPrefs.DEFAULT_SNOOZE_MINUTES, ClockPrefs.sanitizeSnoozeMinutes(-10L))
        assertEquals(ClockPrefs.MAX_SNOOZE_MINUTES, ClockPrefs.sanitizeSnoozeMinutes(999L))
        assertEquals(ClockPrefs.DEFAULT_GRADUAL_SECONDS, ClockPrefs.sanitizeGradualSeconds(null))
        assertEquals(ClockPrefs.DEFAULT_GRADUAL_SECONDS, ClockPrefs.sanitizeGradualSeconds(-1L))
        assertEquals(ClockPrefs.MAX_GRADUAL_SECONDS, ClockPrefs.sanitizeGradualSeconds(500L))
        assertEquals(listOf(1000L, 2500L), ClockPrefs.parseStopwatchLapsMs("1000,bad,-5, 2500 "))
        assertEquals(0L, ClockPrefs.sanitizeNonNegativeMillis(-42L))
    }

    @Test
    fun wearClockStoreRecoversCleanlyFromCorruptJson() {
        val store = WearClockStore.get(ctx)
        store.file.parentFile?.mkdirs()
        store.file.writeText("{not valid json")
        WearClockStore.resetForTest()

        val recovered = WearClockStore.get(ctx)
        assertTrue(
            recovered.state.value.snapshot.alarms
                .isEmpty(),
        )
        assertTrue(
            recovered.state.value.timers
                .isEmpty(),
        )
    }

    @Test
    fun dualTimeBaseHandlesNullAndRebootSafely() {
        assertEquals(
            500L,
            DualTimeBase.elapsedMs(wallStartMs = 1_000L, monoStartMs = 100L, wallNowMs = 9_999L, monoNowMs = 600L),
        )
        assertEquals(
            300L,
            DualTimeBase.elapsedMs(wallStartMs = 1_000L, monoStartMs = null, wallNowMs = 1_300L, monoNowMs = 50L),
        )
        assertEquals(
            0L,
            DualTimeBase.elapsedMs(wallStartMs = 2_000L, monoStartMs = 500L, wallNowMs = 1_000L, monoNowMs = 100L),
        )
    }

    @Test
    fun expandedAlarmScreenAndAccessibilitySemanticsRender() {
        val alarms =
            listOf(
                Alarm(LocalTime(6, 30), "Run", enabled = true, days = 0b0000010, id = 1),
                Alarm(LocalTime(8, 0), "Standup", enabled = false, days = 0b0111110, id = 2),
                Alarm(LocalTime(22, 0), "Wind down", enabled = true, days = 0, id = 3),
            )
        rule.setContent {
            CompositionLocalProvider(LocalNavResultRegistry provides NavResultRegistry()) {
                AlarmScreen(
                    backStack = NavBackStack(arrayOf<Route>(Route.Alarm)),
                    state = AlarmUiState(alarms = alarms, is24Hour = true),
                    actions = AlarmActions.Noop,
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Run").assertExists()
        rule.onNodeWithText("Standup").assertExists()
        rule.onNodeWithText("Wind down").assertExists()
        rule.onNodeWithContentDescription(ctx.getString(R.string.cd_toggle_alarm, "Run, 06:30")).assertExists()
    }

    @Test
    fun timerKeypadProvidesAccessibleBackspaceAndStartDescriptions() {
        rule.setContent {
            TimerKeypadContent(
                paddingValues =
                    androidx.compose.foundation.layout
                        .PaddingValues(),
                onStart = { _, _ -> },
                onCancel = {},
                showCancel = true,
                initialInput = "130",
            )
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription(ctx.getString(R.string.cd_backspace)).assertExists()
        rule.onNodeWithContentDescription(ctx.getString(R.string.cd_start_timer)).assertExists()
        rule.onNodeWithContentDescription(ctx.getString(R.string.cd_cancel_new_timer)).assertExists()
    }
}
