package com.vayunmathur.launcher.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.SwipeToDismissBox
import androidx.wear.compose.foundation.rememberSwipeToDismissBoxState
import com.vayunmathur.launcher.data.WearLauncherStore

/**
 * Watch launcher entry. Stock Wear OS has exactly one drawer surface
 * (sysui's AllAppsLauncherActivity); this activity is that single surface.
 * Swipe right (or stem/back, the activity's default back) dismisses it,
 * returning to whatever was underneath — the watch face on stock, the
 * previous task here. It renders from installed apps + the last synced
 * favorites, fully offline.
 */
class WearMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No Bluetooth prompt here: the Watch app owns the conduit link
        // and its permission. With the Watch app absent the bridge stays
        // NotInstalled/Unavailable and the local store keeps working.
        val store = WearLauncherStore.get(this)
        com.vayunmathur.launcher.sync.WearLinkBridge.get(this)
        store.publishWatchState()
        setContent {
            MaterialTheme {
                val swipeState = rememberSwipeToDismissBoxState()
                SwipeToDismissBox(
                    state = swipeState,
                    onDismissed = { finish() },
                ) { isBackground ->
                    if (!isBackground) {
                        WearLauncherScreen(store = store)
                    }
                }
            }
        }
    }
}
