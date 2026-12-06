package com.vayunmathur.clock.ui

import androidx.compose.runtime.Composable
import androidx.wear.compose.foundation.pager.rememberPagerState
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.platform.WatchRingNotifier
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Watch clock entry: the root is a swipeable pager over the watch Clock
 * pages (home time face, world clocks, alarms, timers, stopwatch);
 * alarm detail pushes over it on the shell's back stack. Everything
 * renders from the locally persisted store so it works with the phone
 * absent.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearClockStore>(WearRoute.Home) {
    // No Bluetooth prompt here: the Watch app owns the conduit link
    // and its permission. With the Watch app absent the bridge stays
    // NotInstalled/Unavailable and the local store keeps working.
    override fun createStore() =
        WearClockStore.get(this).also {
            WatchRingNotifier.ensureChannel(this)
            WearLinkBridge.get(this)
            WearLinkBridge.publishWatchState(this)
        }

    @Composable
    override fun Screen(
        route: WearRoute,
        navigate: (WearRoute) -> Unit,
    ) {
        // Hoisted above the route switch: pushing alarm detail and
        // popping back returns to the pager page the user left.
        val pagerState = rememberPagerState(initialPage = 0) { WearClockPage.entries.size }
        when (val current = route) {
            WearRoute.Home ->
                WearPagerScreen(
                    store = store,
                    pagerState = pagerState,
                    onOpenAlarm = { navigate(WearRoute.AlarmDetail(it)) },
                )
            is WearRoute.AlarmDetail ->
                WearAlarmDetailScreen(
                    store = store,
                    alarmId = current.alarmId,
                    onBack = { navigate(WearRoute.Home) },
                )
        }
    }
}
