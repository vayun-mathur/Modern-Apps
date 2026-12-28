package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.vayunmathur.auto.platform.CarMediaBrowserState
import com.vayunmathur.auto.platform.CarMediaItem
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.Surface

/** Display mode of the generic Coolwalk media app screen (`Route.MediaApp`). */
enum class CarMediaAppMode {
    BROWSE,
    NOW_PLAYING,
}

/** Callbacks emitted by [CarMediaAppScreen]. */
@Immutable
data class CarMediaAppCallbacks(
    val onSelectTab: (String) -> Unit = {},
    val onBrowseInto: (CarMediaItem) -> Unit = {},
    val onNavigateUp: () -> Unit = {},
    val onPlayItem: (CarMediaItem) -> Unit = {},
    val onPlayPause: () -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onSeekTo: (Long) -> Unit = {},
    val onCustomAction: (String) -> Unit = {},
    val onPlayQueueIndex: (Int) -> Unit = {},
)

/**
 * Generic Coolwalk media browser and Now Playing host (`Route.MediaApp`):
 * hosts ANY Android Auto media app (`MediaBrowserService` / `MediaLibraryService`)
 * inside a dark `24dp` rounded Coolwalk card with switchable [CarMediaBrowsePane]
 * and [CarMediaNowPlayingPane] views.
 */
@Composable
fun CarMediaAppScreen(
    browserState: CarMediaBrowserState,
    nowPlaying: NowPlayingInfo?,
    callbacks: CarMediaAppCallbacks,
    modifier: Modifier = Modifier,
    initialMode: CarMediaAppMode = CarMediaAppMode.BROWSE,
) {
    var mode by remember(browserState.appId, initialMode) { mutableStateOf(initialMode) }
    val palette = CoolwalkDarkPalette

    CompositionLocalProvider(LocalCarPalette provides palette) {
        Surface(
            modifier = modifier.fillMaxSize(),
            shape = LocalCarCardShape.current,
            color = palette.cardSurface,
        ) {
            when (mode) {
                CarMediaAppMode.BROWSE ->
                    CarMediaBrowsePane(
                        state = browserState,
                        nowPlaying = nowPlaying,
                        callbacks =
                            CarMediaBrowseCallbacks(
                                onSwitchToNowPlaying = { mode = CarMediaAppMode.NOW_PLAYING },
                                onSelectTab = callbacks.onSelectTab,
                                onBrowseInto = callbacks.onBrowseInto,
                                onNavigateUp = callbacks.onNavigateUp,
                                onPlayItem = { item ->
                                    callbacks.onPlayItem(item)
                                    mode = CarMediaAppMode.NOW_PLAYING
                                },
                                onPlayPause = callbacks.onPlayPause,
                            ),
                    )
                CarMediaAppMode.NOW_PLAYING ->
                    CarMediaNowPlayingPane(
                        appLabel = browserState.appLabel,
                        appIcon = browserState.appIcon,
                        nowPlaying = nowPlaying,
                        onSwitchToBrowse = { mode = CarMediaAppMode.BROWSE },
                        callbacks = callbacks,
                    )
            }
        }
    }
}
