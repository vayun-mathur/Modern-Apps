package com.vayunmathur.watch.wear.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.mediacontrols.rotaryVolumeDelta
import com.vayunmathur.watch.wear.service.MediaControlsBridge

/**
 * Separate media-controls activity: the launcher entry and the
 * ongoing-notification tap target. The conduit status activity
 * ([WearMainActivity]) is untouched and shows only its own screen.
 *
 * Rotary crown scroll adjusts phone volume (one detent, one step),
 * mirroring the stock app's rotary volume input.
 */
class MediaControlsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MediaControlsBridge.start(this)
        setContent {
            MaterialTheme {
                Scaffold {
                    val state by MediaControlsBridge.state.collectAsState()
                    val focusRequester = remember { FocusRequester() }
                    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
                    Box(
                        modifier = Modifier.fillMaxSize()
                            .background(MaterialTheme.colors.background)
                            .focusRequester(focusRequester)
                            .focusable()
                            .onRotaryScrollEvent { event ->
                                val steps = if (event.verticalScrollPixels > 0f) 1 else -1
                                MediaControlsBridge.sendOp(
                                    MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = rotaryVolumeDelta(steps)),
                                )
                                true
                            },
                    ) {
                        MediaControlsContent(state = state, onOp = MediaControlsBridge::sendOp)
                    }
                }
            }
        }
    }
}
