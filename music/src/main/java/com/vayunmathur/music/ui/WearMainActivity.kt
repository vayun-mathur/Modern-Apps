package com.vayunmathur.music.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.sync.WearLinkBridge

/**
 * Watch music entry: mirrors the phone's pages (tabs, details, now playing,
 * queue, search) rendered only from cached page snapshots + streamed
 * playback state, so visited pages work offline. Playback itself always
 * happens on the phone; this UI only sends ops and reflects state.
 */
class WearMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No Bluetooth prompt here: the Watch app owns the conduit link
        // and its permission. With the Watch app absent the bridge stays
        // NotInstalled/Unavailable and the local store keeps working.
        val store = WearMusicStore.get(this).also {
            WearLinkBridge.get(this)
            it.publishWatchState()
        }
        setContent {
            MaterialTheme {
                var route by remember { mutableStateOf<WearRoute>(WearRoute.Home) }
                WearMusicRoot(store = store, route = route, onRoute = { route = it })
            }
        }
    }
}
