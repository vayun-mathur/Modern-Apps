package com.vayunmathur.clock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import androidx.wear.compose.material.MaterialTheme as WearMaterialTheme
import androidx.wear.compose.material.Text as WearText
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.clock.domain.DisplayOnlyReason
import com.vayunmathur.clock.domain.WatchStopwatch
import com.vayunmathur.clock.domain.WearAlarmDisplayState
import com.vayunmathur.clock.platform.AlarmActions
import com.vayunmathur.clock.platform.AlarmUiState
import com.vayunmathur.clock.platform.ClockUiState
import com.vayunmathur.clock.platform.StopwatchActions
import com.vayunmathur.clock.platform.StopwatchUiState
import com.vayunmathur.clock.platform.TimerActions
import com.vayunmathur.clock.platform.TimerUiState
import com.vayunmathur.clock.ui.components.AlarmRingingScreen
import com.vayunmathur.clock.ui.dialogs.NewAlarmDialogContent
import com.vayunmathur.clock.ui.dialogs.SelectTimeZonesDialogCard
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"
private const val WEEKDAYS = 0b0111110
private val MORNING = Instant.parse("2026-02-13T17:41:09Z")

/**
 * Non-store translation-context previews for `:clock` (`group = "translate"`).
 *
 * Covers empty states, banners, ringing screen, timer states, dialog empty-search
 * state, paused/long-lap stopwatch, snackbars, and Wear stopwatch/detail strings
 * so `metadata_data/photos/clock/strings.json` gives translators an exact red-box
 * crop for every UI string without cluttering F-Droid store listings.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-alarm-empty-banner", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90AlarmEmptyBanner() {
        DynamicTheme(darkTheme = true) {
            Column(Modifier.fillMaxSize()) {
                FullscreenRevokedBannerContent(onOpenSettings = {})
                Box(Modifier.weight(1f)) {
                    AlarmScreen(
                        backStack = rememberNavBackStack<Route>(Route.Alarm),
                        state = AlarmUiState(alarms = emptyList()),
                        actions = AlarmActions.Noop,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-alarm-ringing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91AlarmRinging() {
        DynamicTheme(darkTheme = true) {
            AlarmRingingScreen(
                alarmTime = "6:30 AM",
                alarmName = "Wake up",
                snoozeMinutes = 5,
                onDismiss = {},
                onSnooze = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-timers-running-paused", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92TimersRunningPaused() {
        DynamicTheme(darkTheme = true) {
            TimerScreen(
                state =
                    TimerUiState(
                        now = { MORNING },
                        timers =
                            listOf(
                                Timer(
                                    isRunning = true,
                                    name = "Pasta",
                                    remainingStartTime = MORNING,
                                    remainingLength = 6.minutes + 42.seconds,
                                    totalLength = 10.minutes,
                                    id = 1,
                                ),
                                Timer(
                                    isRunning = false,
                                    name = "Tea",
                                    remainingStartTime = MORNING,
                                    remainingLength = 2.minutes + 15.seconds,
                                    totalLength = 5.minutes,
                                    id = 2,
                                ),
                            ),
                    ),
                actions = TimerActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-timer-completed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93TimerCompleted() {
        DynamicTheme(darkTheme = true) {
            TimerScreen(
                state =
                    TimerUiState(
                        now = { MORNING },
                        timers =
                            listOf(
                                Timer(
                                    isRunning = false,
                                    name = "Laundry",
                                    remainingStartTime = MORNING,
                                    remainingLength = Duration.ZERO,
                                    totalLength = 30.minutes,
                                    id = 3,
                                ),
                            ),
                    ),
                actions = TimerActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-timer-keypad-cancel", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94TimerKeypadCancel() {
        DynamicTheme(darkTheme = true) {
            TimerScreen(
                state =
                    TimerUiState(
                        now = { MORNING },
                        timers =
                            listOf(
                                Timer(
                                    isRunning = false,
                                    name = "Tea",
                                    remainingStartTime = MORNING,
                                    remainingLength = 2.minutes + 15.seconds,
                                    totalLength = 5.minutes,
                                    id = 2,
                                ),
                            ),
                    ),
                actions = TimerActions.Noop,
                initialAddingTimer = true,
                initialKeypadInput = "500",
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-world-clock-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95WorldClockEmpty() {
        DynamicTheme(darkTheme = true) {
            WorldClockScreen(
                backStack = rememberNavBackStack<Route>(Route.WorldClock),
                state =
                    ClockUiState(
                        now = { MORNING },
                        zone = TimeZone.of("America/Los_Angeles"),
                        worldClocks = emptyList(),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-select-cities-no-match", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SelectCitiesNoMatch() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                SelectTimeZonesDialogCard(
                    options = emptyList(),
                    selectedCities = emptySet(),
                    searchQuery = "Atlantis",
                    onSearchChange = {},
                    onToggle = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-stopwatch-paused-long-lap", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97StopwatchPausedLongLap() {
        DynamicTheme(darkTheme = true) {
            StopwatchScreen(
                state =
                    StopwatchUiState(
                        isRunning = false,
                        countingTime = 1.hours + 15.minutes + 9.seconds + 340.milliseconds,
                        lapTimes =
                            listOf(
                                1.hours + 2.minutes + 3.seconds + 450.milliseconds,
                                1.hours + 15.minutes + 9.seconds + 340.milliseconds,
                            ),
                    ),
                actions = StopwatchActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-alarm-empty-label", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98AlarmEmptyLabel() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                AlarmScreen(
                    backStack = rememberNavBackStack<Route>(Route.Alarm),
                    state =
                        AlarmUiState(
                            alarms =
                                listOf(
                                    Alarm(
                                        time = LocalTime(7, 0),
                                        name = "",
                                        enabled = true,
                                        days = WEEKDAYS,
                                        id = 10,
                                    ),
                                ),
                        ),
                    actions = AlarmActions.Noop,
                    initialExpandedAlarmId = 10L,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-snackbar-no-ringtone", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99SnackbarNoRingtone() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                AlarmSettingsContent(
                    ringtoneUri = null,
                    vibrate = true,
                    snoozeMinutes = 5,
                    gradualVolumeSeconds = 0,
                    onNavigateBack = {},
                    onRingtoneClick = {},
                    onVibrateChange = {},
                    onSnoozeChange = {},
                    onGradualChange = {},
                )
                Snackbar(modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                    Text(stringResource(R.string.no_ringtone_picker_found))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-snackbar-save-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aSnackbarSaveFailed() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                AlarmSettingsContent(
                    ringtoneUri = null,
                    vibrate = true,
                    snoozeMinutes = 5,
                    gradualVolumeSeconds = 0,
                    onNavigateBack = {},
                    onRingtoneClick = {},
                    onVibrateChange = {},
                    onSnoozeChange = {},
                    onGradualChange = {},
                )
                Snackbar(modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                    Text(stringResource(R.string.error_save_failed))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99b-wear-stopwatch-laps", device = ROUND, group = "translate")
    @Composable
    fun Preview99bWearStopwatchLaps() {
        PreviewStringCapture {
            WearMaterialTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(WearMaterialTheme.colors.background),
                ) {
                    WearStopwatchContent(
                        stopwatch =
                            WatchStopwatch(
                                running = false,
                                lapsMillis = listOf(45_230L),
                            ),
                        elapsed = 45_230L,
                        onToggle = {},
                        onLap = {},
                        onReset = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99c-wear-alarm-detail-snackbar", device = ROUND, group = "translate")
    @Composable
    fun Preview99cWearAlarmDetailSnackbar() {
        PreviewStringCapture {
            WearMaterialTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(WearMaterialTheme.colors.background),
                ) {
                    WearAlarmDetailContent(
                        alarm =
                            WearClockAlarm(
                                alarmId = 1,
                                label = "Wake up",
                                hour = 7,
                                minute = 0,
                                daysMask = WEEKDAYS,
                                enabled = true,
                            ),
                        state = WearAlarmDisplayState.DisplayOnly(DisplayOnlyReason.NOT_YET_ARMED),
                        is24Hour = false,
                        canScheduleExact = false,
                        onRearm = {},
                        onOpenExactSettings = {},
                        onOpenOnPhone = {},
                    )
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 18.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(WearMaterialTheme.colors.surface)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        WearText(
                            text = stringResource(R.string.cannot_open_exact_alarm_settings),
                            style = WearMaterialTheme.typography.caption2,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99d-new-alarm-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dNewAlarmEmpty() {
        DynamicTheme(darkTheme = true) {
            NewAlarmDialogContent(
                initialHour = 7,
                initialMinute = 30,
                initialMessage = null,
                is24Hour = false,
                onDismiss = {},
                onConfirm = { _, _ -> },
            )
        }
    }
}
