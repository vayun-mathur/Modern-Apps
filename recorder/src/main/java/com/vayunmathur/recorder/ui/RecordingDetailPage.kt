package com.vayunmathur.recorder.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.Route
import com.vayunmathur.recorder.domain.cleanEditedTranscript
import com.vayunmathur.recorder.platform.AudioPlayer
import com.vayunmathur.recorder.platform.RecorderViewModel
import com.vayunmathur.recorder.platform.RecordingDetailActions
import com.vayunmathur.recorder.platform.RecordingDetailUiState
import com.vayunmathur.recorder.platform.RecordingTranscriber
import com.vayunmathur.recorder.platform.shareRecordingIntent
import kotlinx.coroutines.delay

/**
 * Binds one recording to the stateless [RecordingDetailScreen]: owns
 * the [AudioPlayer] (prepared on entry, released on leave so playback
 * always stops when the user navigates away) and its position ticker.
 */
@Composable
fun RecordingDetailPage(
    backStack: NavBackStack<Route>,
    viewModel: RecorderViewModel,
    id: Long,
) {
    val recording by viewModel.recordingFlow(id).collectAsStateWithLifecycle(initialValue = null)
    var hasLoaded by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    val context = LocalContext.current
    val shareLabel = stringResource(R.string.share_recording)
    val messenger = rememberMessenger()
    val unavailableMessage = stringResource(R.string.transcript_unavailable)
    var isTranscribing by remember { mutableStateOf(false) }
    var liveTranscript by remember { mutableStateOf("") }

    val transcriber =
        remember {
            RecordingTranscriber(
                context,
                object : RecordingTranscriber.Callbacks {
                    override fun onPreview(text: String) {
                        liveTranscript = text
                    }

                    override fun onFinished(text: String) {
                        isTranscribing = false
                        viewModel.saveTranscript(id, text)
                    }

                    override fun onUnavailable() {
                        isTranscribing = false
                        messenger.show(unavailableMessage)
                    }

                    override fun onError(message: String) {
                        isTranscribing = false
                        messenger.show(message)
                    }
                },
            )
        }

    val player =
        remember {
            AudioPlayer(onCompletion = {
                isPlaying = false
                positionMs = 0L
            })
        }

    // Prepare once per recording id; release on leave (stop on leave).
    DisposableEffect(id) {
        onDispose {
            player.release()
            transcriber.destroy()
        }
    }
    LaunchedEffect(recording?.id, recording?.fileName) {
        val current = recording ?: return@LaunchedEffect
        hasLoaded = true
        val prepared = player.prepare(viewModel.fileFor(current))
        if (prepared) {
            durationMs = player.durationMs.toLong().takeIf { it > 0 } ?: current.durationMs
            positionMs = 0L
        } else {
            viewModel.onPlaybackFailed()
        }
    }
    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            positionMs = player.positionMs.toLong()
            delay(250L)
        }
    }

    RecordingDetailScreen(
        state =
            RecordingDetailUiState(
                recording = recording,
                hasLoaded = hasLoaded,
                isPlaying = isPlaying,
                positionMs = positionMs,
                durationMs = durationMs,
                isTranscribing = isTranscribing,
                liveTranscript = liveTranscript,
            ),
        actions =
            object : RecordingDetailActions {
                override fun back() = backStack.pop()

                override fun togglePlayback() {
                    if (isPlaying) {
                        player.pause()
                        isPlaying = false
                    } else {
                        player.play()
                        isPlaying = true
                    }
                }

                override fun seekTo(targetMs: Long) {
                    player.seekTo(targetMs.toInt())
                    positionMs = targetMs
                }

                override fun rename() {
                    val current = recording ?: return
                    backStack.add(Route.RenameRecordingDialog(current.id, current.title))
                }

                override fun delete() {
                    val current = recording ?: return
                    backStack.add(Route.DeleteRecordingDialog(current.id, current.title))
                }

                override fun share() {
                    val current = recording ?: return
                    val intent = shareRecordingIntent(context, current, viewModel.fileFor(current))
                    context.startActivity(Intent.createChooser(intent, shareLabel))
                }

                override fun transcribe() {
                    val current = recording ?: return
                    player.pause()
                    isPlaying = false
                    liveTranscript = current.transcript
                    isTranscribing = true
                    transcriber.start(viewModel.fileFor(current))
                }

                override fun saveTranscript(text: String) {
                    viewModel.saveTranscript(id, cleanEditedTranscript(text))
                }
            },
    )
}
