package com.vayunmathur.clock.ui

import androidx.compose.runtime.Composable

/**
 * Standalone watch Alarm launcher entry: shows synced alarms and pushes
 * [WearAlarmRoute.Detail] within its own task. Completely disconnected from
 * Clock, Timer, and Stopwatch; back from the alarm list exits Alarm cleanly.
 */
class WearAlarmActivity : WearClockShellActivity<WearAlarmRoute>(WearAlarmRoute.List) {
    @Composable
    override fun Screen(
        route: WearAlarmRoute,
        navigate: (WearAlarmRoute) -> Unit,
    ) {
        when (route) {
            WearAlarmRoute.List ->
                WearAlarmsScreen(
                    store = store,
                    onOpenAlarm = { navigate(WearAlarmRoute.Detail(it)) },
                )
            is WearAlarmRoute.Detail ->
                WearAlarmDetailScreen(
                    store = store,
                    alarmId = route.alarmId,
                )
        }
    }
}
