package com.vayunmathur.clock.ui

import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.platform.WatchRingNotifier
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearPermissionRequirement
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Shared watch activity shell for the four standalone watch clock apps
 * (Clock, Alarm, Timer, Stopwatch). Gates upfront via `WearPermissionsGate`
 * on notifications (API 33+), exact alarms, and full-screen intents (API 34+),
 * initializes the process-wide [WearClockStore], ensures the ringing
 * notification channel, and warms the conduit bridge.
 */
abstract class WearClockShellActivity<R>(
    initialRoute: R,
) : WearShellActivity<R, WearClockStore>(initialRoute) {
    override fun requiredPermissions(): List<WearPermissionRequirement> =
        listOf(
            WearPermissionRequirement.notifications(),
            WearPermissionRequirement.ExactAlarms,
            WearPermissionRequirement.FullScreenIntent,
        )

    // No Bluetooth prompt here: the Watch app owns the conduit link
    // and its permission. With the Watch app absent the bridge stays
    // NotInstalled/Unavailable and the local store keeps working.
    override fun createStore(): WearClockStore =
        WearClockStore.get(this).also {
            it.ensureMigratedIfUnlocked()
            WatchRingNotifier.ensureChannel(this)
            WearLinkBridge.get(this)
            WearLinkBridge.publishWatchState(this)
        }
}
