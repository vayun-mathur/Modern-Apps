package com.vayunmathur.screentime.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Snackbar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TimePicker
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.data.AppTimer
import com.vayunmathur.screentime.data.PausedApps
import com.vayunmathur.screentime.data.WindDownSchedule
import com.vayunmathur.screentime.platform.AppDetailsUiState
import com.vayunmathur.screentime.platform.ScreenTimeUiState
import com.vayunmathur.screentime.platform.TimedApp
import com.vayunmathur.screentime.platform.UsageBar
import com.vayunmathur.screentime.platform.UsagePeriod
import java.time.LocalDate

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private val ANCHOR = LocalDate.of(2026, 10, 19)

/** Fixed future epoch millis (2099-10-19T23:30:00Z) so manual wind-down renders as active deterministically. */
private const val MANUAL_WINDDOWN_END_MS = 4_096_059_000_000L

/**
 * Non-store translation-context previews (`group = "translate"`) covering empty states,
 * day view, paused rows, spent-timer friction, active manual wind-down, dialogs, and snackbars.
 */
class TranslatePreviews {
    private val dayBars =
        List(24) { hour ->
            val millis =
                when (hour) {
                    8 -> 1_200_000L
                    12 -> 2_400_000L
                    17 -> 3_000_000L
                    20 -> 3_600_000L
                    21 -> 2_400_000L
                    else -> 0L
                }
            UsageBar(label = "%02d".format(hour), millis = millis)
        }

    private val zeroWeekBars =
        listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").map { UsageBar(it, 0L) }

    private val sampleApps =
        listOf(
            TimedApp(
                packageName = "com.example.social",
                label = "Social App",
                usedMillis = 7_200_000L,
                timer = AppTimer("com.example.social", 60),
            ),
            TimedApp(
                packageName = "com.example.video",
                label = "Video App",
                usedMillis = 4_200_000L,
                timer = null,
            ),
            TimedApp(
                packageName = "com.example.mail",
                label = "Mail App",
                usedMillis = 1_200_000L,
                timer = AppTimer("com.example.mail", 30),
            ),
        )

    private val noActions =
        DashboardActions(
            onSetPeriod = {},
            onSetAnchor = {},
            onOpenApp = {},
        )

    @PreviewTest
    @Preview(name = "90-dashboard-day-paused", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90DashboardDayPaused() {
        DynamicTheme(darkTheme = true) {
            DashboardScreen(
                state =
                    ScreenTimeUiState(
                        period = UsagePeriod.Day,
                        anchorDate = ANCHOR,
                        chart = dayBars,
                        totalMillis = 12_600_000L,
                        averageMillis = 525_000L,
                        apps = sampleApps,
                        paused = PausedApps(pausedPackages = listOf("com.example.video")),
                        loading = false,
                        hasUsageAccess = true,
                        installedLoaded = true,
                    ),
                actions = noActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-dashboard-no-usage", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91DashboardNoUsage() {
        DynamicTheme(darkTheme = true) {
            DashboardScreen(
                state =
                    ScreenTimeUiState(
                        period = UsagePeriod.Week,
                        anchorDate = ANCHOR,
                        chart = zeroWeekBars,
                        totalMillis = 0L,
                        averageMillis = 0L,
                        apps = emptyList(),
                        loading = false,
                        hasUsageAccess = true,
                        installedLoaded = true,
                    ),
                actions = noActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-dashboard-no-apps", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92DashboardNoApps() {
        DynamicTheme(darkTheme = true) {
            DashboardScreen(
                state =
                    ScreenTimeUiState(
                        period = UsagePeriod.Week,
                        anchorDate = ANCHOR,
                        chart = emptyList(),
                        totalMillis = 0L,
                        averageMillis = 0L,
                        apps = emptyList(),
                        loading = false,
                        hasUsageAccess = true,
                        installedLoaded = false,
                    ),
                actions = noActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-app-details-no-app", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93AppDetailsNoApp() {
        DynamicTheme(darkTheme = true) {
            AppDetailsScreen(
                state =
                    AppDetailsUiState(
                        packageName = null,
                        label = null,
                        period = UsagePeriod.Week,
                        anchorDate = ANCHOR,
                        hasUsageAccess = true,
                    ),
                onBack = {},
                onSetPeriod = {},
                onSetAnchor = {},
                onPausedChange = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-friction-spent", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94FrictionSpent() {
        DynamicTheme(darkTheme = true) {
            FrictionScreen(
                appLabel = "Social App",
                nudge = false,
                onContinue = {},
                onTakeABreak = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-wind-down-active", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95WindDownActive() {
        DynamicTheme(darkTheme = true) {
            WindDownScreen(
                state =
                    ScreenTimeUiState(
                        period = UsagePeriod.Week,
                        anchorDate = ANCHOR,
                        windDown =
                            WindDownSchedule(
                                enabled = true,
                                startMinute = 22 * 60,
                                endMinute = 7 * 60,
                                daysMask = WindDownSchedule.ALL_DAYS,
                                grayscale = false,
                                doNotDisturb = true,
                            ),
                        loading = false,
                        hasUsageAccess = true,
                        installedLoaded = true,
                        grayscaleSupported = false,
                        manualWindDownEndEpochMs = MANUAL_WINDDOWN_END_MS,
                    ),
                onEnabledChange = {},
                onStartChange = { _, _ -> },
                onEndChange = { _, _ -> },
                onToggleDay = {},
                onGrayscaleChange = {},
                onDndChange = {},
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "96-wind-down-time-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96WindDownTimePicker() {
        DynamicTheme(darkTheme = true) {
            val timeState = rememberTimePickerState(initialHour = 22, initialMinute = 0)
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.winddown_start)) },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        TimePicker(state = timeState)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {}) { Text(stringResource(R.string.save)) }
                },
                dismissButton = {
                    TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-no-access-unavailable-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97NoAccessUnavailableSnackbar() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                DashboardScreen(
                    state =
                        ScreenTimeUiState(
                            period = UsagePeriod.Week,
                            anchorDate = ANCHOR,
                            loading = false,
                            hasUsageAccess = false,
                            installedLoaded = true,
                        ),
                    actions = noActions,
                )
                Snackbar(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 96.dp),
                ) {
                    Text(stringResource(R.string.dashboard_no_access_unavailable))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-save-failed-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98SaveFailedSnackbar() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                WindDownScreen(
                    state =
                        ScreenTimeUiState(
                            period = UsagePeriod.Week,
                            anchorDate = ANCHOR,
                            windDown =
                                WindDownSchedule(
                                    enabled = true,
                                    startMinute = 22 * 60,
                                    endMinute = 7 * 60,
                                    daysMask = WindDownSchedule.ALL_DAYS,
                                    grayscale = true,
                                    doNotDisturb = true,
                                ),
                            loading = false,
                            hasUsageAccess = true,
                            installedLoaded = true,
                            grayscaleSupported = true,
                        ),
                    onEnabledChange = {},
                    onStartChange = { _, _ -> },
                    onEndChange = { _, _ -> },
                    onToggleDay = {},
                    onGrayscaleChange = {},
                    onDndChange = {},
                )
                Snackbar(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 24.dp),
                ) {
                    Text(stringResource(R.string.screentime_save_failed))
                }
            }
        }
    }
}
