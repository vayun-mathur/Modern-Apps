package com.vayunmathur.uniflix.ui.tv

import android.view.KeyEvent
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.media3.common.Player
import com.vayunmathur.uniflix.ui.SKIP_MS
import com.vayunmathur.uniflix.ui.WatchPlayerState

/**
 * Remote/key handling for the TV player: CENTER reveals the overlay,
 * LEFT/RIGHT seek while it is hidden, media keys drive transport directly.
 */
internal fun Modifier.tvWatchKeys(
    player: Player?,
    pickerOpen: Boolean,
    overlayVisible: Boolean,
    onShowOverlay: () -> Unit,
    playerState: WatchPlayerState,
): Modifier =
    onPreviewKeyEvent { event ->
        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
        when (event.nativeKeyEvent.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (player == null) return@onPreviewKeyEvent false
                if (pickerOpen) return@onPreviewKeyEvent false
                if (!overlayVisible) onShowOverlay() else playerState.togglePlay()
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                // Only when the overlay is hidden: CENTER reveals it. While the
                // overlay is up, CENTER must reach the focused overlay button —
                // consuming it here would make play/pause unreachable.
                if (player == null || pickerOpen || overlayVisible) {
                    false
                } else {
                    onShowOverlay()
                    true
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (!pickerOpen && !overlayVisible && player != null) {
                    onShowOverlay()
                    playerState.skipBy(-SKIP_MS)
                    true
                } else {
                    false
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!pickerOpen && !overlayVisible && player != null) {
                    onShowOverlay()
                    playerState.skipBy(SKIP_MS)
                    true
                } else {
                    false
                }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                player?.play()
                true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                player?.pause()
                true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (player != null) playerState.skipBy(SKIP_MS)
                player != null
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (player != null) playerState.skipBy(-SKIP_MS)
                player != null
            }
            else -> false
        }
    }
