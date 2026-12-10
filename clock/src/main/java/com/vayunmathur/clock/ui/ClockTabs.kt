package com.vayunmathur.clock.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.platform.ClockViewModel
import com.vayunmathur.clock.ui.dialogs.NewAlarmDialog
import com.vayunmathur.clock.ui.dialogs.NewTimerDialog
import com.vayunmathur.clock.ui.dialogs.SelectTimeZonesDialog
import com.vayunmathur.library.ui.IconAccessTime
import com.vayunmathur.library.ui.IconAlarm
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconHourglass
import com.vayunmathur.library.ui.IconTimer
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.ui.dialog.TimePickerDialogContent
import com.vayunmathur.library.ui.swipeBetweenRoutes
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.navigateToSiblingOffset

/**
 * The swipeable phone Clock pages, in swipe order: the main clock face,
 * world clock and alarms. A horizontal swipe on the content region moves
 * between exactly these three sibling routes; [Route.Timer] and
 * [Route.Stopwatch] are sibling tabs outside the group, so a swipe while
 * either is on top does nothing.
 */
internal val CLOCK_SWIPE_PAGES: List<Route> = listOf(Route.Clock, Route.WorldClock, Route.Alarm)

/**
 * The five bottom-nav tabs as sibling [Route] destinations: the route-backed
 * [TabbedPagerScaffold] owns the chrome (bottom bar / rail, rendered outside
 * the navigation host so it stays still while content transitions) and resets
 * the stack on tab select, while [MainNavigation] hosted in its content slot
 * renders the tab on top (and any dialog/settings destination pushed over it,
 * with no tab selected). The content region carries
 * [swipeBetweenRoutes] over [CLOCK_SWIPE_PAGES]: a swipe and a bottom-bar
 * tap between the clock face, world clock and alarms are the same sibling
 * switch (replace, never push), so Back and deep links see the real route.
 */
@Composable
fun ClockTabs(
    backStack: NavBackStack<Route>,
    ds: DataStoreUtils,
    clockViewModel: ClockViewModel,
    loadingTabRoute: Route = Route.Alarm,
) {
    val tabs =
        listOf<RouteTab<Route>>(
            RouteTab(Route.Clock, stringResource(R.string.app_name)) { IconAccessTime() },
            RouteTab(Route.WorldClock, stringResource(R.string.label_world_clock)) { IconGlobe() },
            RouteTab(Route.Alarm, stringResource(R.string.label_alarm)) { IconAlarm() },
            RouteTab(Route.Timer, stringResource(R.string.label_timer)) { IconHourglass() },
            RouteTab(Route.Stopwatch, stringResource(R.string.channel_stopwatch_name)) { IconTimer() },
        )
    TabbedPagerScaffold(
        backStack = backStack,
        tabs = tabs,
        loadingRoute = Route.Loading,
        loadingTabRoute = loadingTabRoute,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .swipeBetweenRoutes { offset ->
                    backStack.navigateToSiblingOffset(CLOCK_SWIPE_PAGES, offset)
                },
        ) {
            MainNavigation(backStack) {
                entry<Route.Loading>(metadata = LoadingPage()) {
                    ClockLoadingScreen(
                        onOpenSettings = { backStack.add(Route.AlarmSettings) },
                        onAddAlarm = { backStack.add(Route.NewAlarmDialog()) },
                    )
                }
                entry<Route.Clock>(metadata = SiblingPage()) {
                    ClockPage()
                }
                entry<Route.WorldClock>(metadata = SiblingPage()) {
                    WorldClockPage(backStack, ds, clockViewModel)
                }
                entry<Route.Alarm>(metadata = SiblingPage()) {
                    AlarmPage(backStack, clockViewModel)
                }
                entry<Route.Timer>(metadata = SiblingPage()) {
                    TimerPage(clockViewModel)
                }
                entry<Route.Stopwatch>(metadata = SiblingPage()) {
                    StopwatchPage(clockViewModel)
                }
                entry<Route.AlarmSettings> {
                    AlarmSettingsPage(backStack, ds)
                }
                entry<Route.SelectTimeZonesDialog>(metadata = DialogPage()) {
                    SelectTimeZonesDialog(backStack, ds, clockViewModel)
                }
                entry<Route.NewTimerDialog>(metadata = DialogPage()) { key ->
                    NewTimerDialog(backStack, clockViewModel, key.lengthSeconds, key.message)
                }
                entry<Route.NewAlarmDialog>(metadata = DialogPage()) { key ->
                    NewAlarmDialog(
                        backStack = backStack,
                        clockViewModel = clockViewModel,
                        initialHour = key.hour,
                        initialMinutes = key.minutes,
                        initialMessage = key.message,
                        initialDays = key.days,
                    )
                }
                entry<Route.AlarmSetTimeDialog>(metadata = DialogPage()) {
                    TimePickerDialogContent(backStack, "alarm_set_time_${it.id}", it.time)
                }
            }
        }
    }
}
