package com.vayunmathur.clock.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.wear.compose.foundation.pager.rememberPagerState
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.platform.WatchRingNotifier
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Watch clock entry: the root is a swipeable pager over the watch Clock
 * pages (main clock face, world clock, alarms). Alarm detail, timers
 * and stopwatch push over it on the shell's back stack and pop back to
 * the pager page the user left. Everything renders from the locally
 * persisted store so it works with the phone absent.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearClockStore>(WearRoute.Home) {

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // No Bluetooth prompt here: the Watch app owns the conduit link
    // and its permission. With the Watch app absent the bridge stays
    // NotInstalled/Unavailable and the local store keeps working.
    override fun createStore() =
        WearClockStore.get(this).also {
            it.ensureMigratedIfUnlocked()
            WatchRingNotifier.ensureChannel(this)
            WearLinkBridge.get(this)
            WearLinkBridge.publishWatchState(this)
        }

    @Composable
    override fun Screen(
        route: WearRoute,
        navigate: (WearRoute) -> Unit,
    ) {
        // Hoisted above the route switch: pushing a detail route and
        // popping back returns to the pager page the user left.
        val pagerState = rememberPagerState(initialPage = 0) { WearClockPage.entries.size }
        when (val current = route) {
            WearRoute.Home ->
                WearPagerScreen(
                    store = store,
                    pagerState = pagerState,
                    onOpenAlarm = { navigate(WearRoute.AlarmDetail(it)) },
                    onOpenTimers = { navigate(WearRoute.Timers) },
                    onOpenStopwatch = { navigate(WearRoute.Stopwatch) },
                )
            is WearRoute.AlarmDetail ->
                WearAlarmDetailScreen(
                    store = store,
                    alarmId = current.alarmId,
                    onBack = { navigate(WearRoute.Home) },
                )
            WearRoute.Timers ->
                WearTimersScreen(
                    store = store,
                    onBack = { navigate(WearRoute.Home) },
                )
            WearRoute.Stopwatch ->
                WearStopwatchScreen(
                    store = store,
                    onBack = { navigate(WearRoute.Home) },
                )
        }
    }
}
