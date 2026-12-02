package com.vayunmathur.clock.wear.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.clock.wear.data.WearClockStore
import com.vayunmathur.clock.wear.platform.WatchRingNotifier
import com.vayunmathur.clock.wear.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Watch clock entry: home menu over world clocks (synced), alarms (synced,
 * watch-armed), timers and stopwatch (watch-native). Everything renders
 * from the locally persisted store so it works with the phone absent.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearClockStore>(WearRoute.Home) {

    // No Bluetooth prompt here: the Watch app owns the conduit link
    // and its permission. With the Watch app absent the bridge stays
    // NotInstalled/Unavailable and the local store keeps working.
    override fun createStore() = WearClockStore.get(this).also {
        WatchRingNotifier.ensureChannel(this)
        WearLinkBridge.get(this)
        WearLinkBridge.publishWatchState(this)
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        when (val current = route) {
            WearRoute.Home -> WearHomeScreen(
                onOpen = { navigate(it) },
            )
            WearRoute.World -> WearWorldClockScreen(
                store = store, onBack = { navigate(WearRoute.Home) },
            )
            WearRoute.Alarms -> WearAlarmsScreen(
                store = store,
                onBack = { navigate(WearRoute.Home) },
                onOpenAlarm = { navigate(WearRoute.AlarmDetail(it)) },
            )
            is WearRoute.AlarmDetail -> WearAlarmDetailScreen(
                store = store,
                alarmId = current.alarmId,
                onBack = { navigate(WearRoute.Alarms) },
            )
            WearRoute.Timers -> WearTimersScreen(
                store = store, onBack = { navigate(WearRoute.Home) },
            )
            WearRoute.Stopwatch -> WearStopwatchScreen(
                store = store, onBack = { navigate(WearRoute.Home) },
            )
        }
    }
}
