package com.vayunmathur.music.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.music.data.WearMusicStore
import com.vayunmathur.music.sync.WearLinkBridge

/**
 * Watch music entry: mirrors the phone's pages (tabs, details, now playing,
 * queue, search) rendered only from cached page snapshots + streamed
 * playback state, so visited pages work offline. Subclasses [WearShellActivity]
 * so system back pops one route at a time and screens render on Wear OLED black.
 * Playback itself always happens on the phone; this UI only sends ops and
 * reflects state.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearMusicStore>(WearRoute.Home) {

    override fun createStore(): WearMusicStore =
        WearMusicStore.get(this).also {
            // No Bluetooth prompt here: the Watch app owns the conduit link
            // and its permission. With the Watch app absent the bridge stays
            // NotInstalled/Unavailable and the local store keeps working.
            WearLinkBridge.get(this)
            it.publishWatchState()
        }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        WearMusicRoot(store = store, route = route, onRoute = navigate)
    }
}
