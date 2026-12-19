package com.vayunmathur.clock.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.platform.WatchRingNotifier
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Shared watch activity shell for the four standalone watch clock apps
 * (Clock, Alarm, Timer, Stopwatch). Initializes the process-wide
 * [WearClockStore], ensures the ringing notification channel, warms the
 * conduit bridge, and requests notification permission on API 33+.
 */
abstract class WearClockShellActivity<R>(
    initialRoute: R,
) : WearShellActivity<R, WearClockStore>(initialRoute) {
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
    override fun createStore(): WearClockStore =
        WearClockStore.get(this).also {
            it.ensureMigratedIfUnlocked()
            WatchRingNotifier.ensureChannel(this)
            WearLinkBridge.get(this)
            WearLinkBridge.publishWatchState(this)
        }
}
