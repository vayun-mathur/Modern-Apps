package com.vayunmathur.music.ui.components

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCast
import com.vayunmathur.library.ui.IconCastConnected
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.music.R
import com.vayunmathur.music.platform.CastPlayback
import com.vayunmathur.music.platform.NowPlayingUiState
import com.vayunmathur.sdk.cast.CastClient
import com.vayunmathur.sdk.cast.CastPickerContract
import kotlinx.coroutines.launch

private const val CAST_TAG = "CastButton"

/**
 * Puts this track on a television, or stops doing so.
 *
 * Talks to [CastPlayback] directly rather than through `MusicActions`: the picker is an
 * `ActivityResultContract`, so the launcher lives in a composable, and `CastQueue` owns
 * offering tracks once the session opens. Absent entirely when Cast is not installed.
 */
@Composable
fun CastButton(state: NowPlayingUiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    val castState by CastPlayback.state.collectAsState()
    val growing by CastPlayback.growing.collectAsState()

    val supported = remember { CastPlayback.support(context) == CastClient.Support.READY }
    if (!supported) return

    val song = state.song
    val castFailedMsg = stringResource(R.string.cast_connect_failed)
    val castPickerUnavailableMsg = stringResource(R.string.cast_picker_unavailable)

    val picker =
        rememberLauncherForActivityResult(CastPickerContract()) { connected ->
            if (!connected) return@rememberLauncherForActivityResult
            scope.launch {
                if (!CastPlayback.open(context)) {
                    messenger.show(castFailedMsg)
                }
            }
        }

    CastButtonContent(
        castState = castState,
        preparing = growing != null,
        canStartCast = song != null,
        onStartCast = {
            try {
                picker.launch(Unit)
            } catch (e: ActivityNotFoundException) {
                Log.error(CAST_TAG, "Cast picker activity unavailable", e)
                messenger.show(castPickerUnavailableMsg)
            } catch (e: SecurityException) {
                Log.error(CAST_TAG, "Cast picker launch refused", e)
                messenger.show(castFailedMsg)
            }
        },
        onStopCast = { CastPlayback.close() },
    )
}

@Composable
internal fun CastButtonContent(
    castState: CastPlayback.State,
    preparing: Boolean,
    canStartCast: Boolean,
    onStartCast: () -> Unit,
    onStopCast: () -> Unit,
) {
    when (val active = castState) {
        is CastPlayback.State.Casting -> {
            val desc =
                if (preparing) {
                    stringResource(R.string.a11y_cast_preparing, active.receiverName)
                } else {
                    stringResource(R.string.a11y_cast_connected_to, active.receiverName)
                }
            IconButton(
                onClick = onStopCast,
                modifier = Modifier.semantics { contentDescription = desc },
            ) {
                if (preparing) {
                    Text("\u2026")
                } else {
                    IconCastConnected(tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        CastPlayback.State.Connecting -> {
            val connectingDesc = stringResource(R.string.a11y_cast_connecting)
            IconButton(
                onClick = {},
                enabled = false,
                modifier =
                    Modifier.semantics {
                        contentDescription = connectingDesc
                        liveRegion = LiveRegionMode.Polite
                    },
            ) {
                Text("\u2026")
            }
        }
        CastPlayback.State.Idle -> {
            IconButton(
                onClick = onStartCast,
                enabled = canStartCast,
            ) {
                IconCast()
            }
        }
    }
}
