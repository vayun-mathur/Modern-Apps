package com.vayunmathur.recorder.ui

import android.Manifest
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.Route
import com.vayunmathur.recorder.data.Recording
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
    var recording by remember(id) { mutableStateOf<Recording?>(null) }
    var hasLoaded by remember(id) { mutableStateOf(false) }
    var isPlaying by remember(id) { mutableStateOf(false) }
    var positionMs by remember(id) { mutableLongStateOf(0L) }
    var durationMs by remember(id) { mutableLongStateOf(0L) }
    val context = LocalContext.current
    val shareLabel = stringResource(R.string.share_recording)
    val playbackFailedMessage = stringResource(R.string.playback_failed)
    val permissionMessage = stringResource(R.string.microphone_permission_needed)
    val transcriptSavedMessage by rememberUpdatedState(stringResource(R.string.transcript_saved))
    val noSpeechMessage by rememberUpdatedState(stringResource(R.string.transcript_no_speech))
    val unavailableMessage by rememberUpdatedState(stringResource(R.string.transcript_unavailable))
    val messenger = rememberMessenger()
    var isTranscribing by remember(id) { mutableStateOf(false) }
    var liveTranscript by remember(id) { mutableStateOf("") }

    LaunchedEffect(id) {
        viewModel.recordingFlow(id).collect { current ->
            recording = current
            hasLoaded = true
        }
    }

    val transcriber =
        remember(id) {
            RecordingTranscriber(
                context,
                object : RecordingTranscriber.Callbacks {
                    override fun onPreview(text: String) {
                        liveTranscript = text
                    }

                    override fun onFinished(text: String) {
                        isTranscribing = false
                        viewModel.saveTranscript(id, text)
                        messenger.show(if (text.isNotBlank()) transcriptSavedMessage else noSpeechMessage)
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
        remember(id) {
            AudioPlayer(onCompletion = {
                isPlaying = false
                positionMs = 0L
            })
        }

    val requestMicForTranscribe =
        rememberPermissionRequest(Manifest.permission.RECORD_AUDIO) { granted ->
            if (!granted) {
                messenger.show(permissionMessage)
                return@rememberPermissionRequest
            }
            val current = recording ?: return@rememberPermissionRequest
            if (isTranscribing) return@rememberPermissionRequest
            player.pause()
            isPlaying = false
            liveTranscript = current.transcript
            isTranscribing = true
            transcriber.start(viewModel.fileFor(current))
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
        isPlaying = false
        positionMs = 0L
        val prepared = player.prepare(viewModel.fileFor(current))
        if (prepared) {
            durationMs = player.durationMs.toLong().takeIf { it > 0 } ?: current.durationMs
        } else {
            durationMs = 0L
            messenger.show(playbackFailedMessage)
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
                    } else if (player.play()) {
                        isPlaying = true
                    } else {
                        messenger.show(playbackFailedMessage)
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
                    if (recording == null || isTranscribing) return
                    requestMicForTranscribe()
                }

                override fun saveTranscript(text: String) {
                    viewModel.saveTranscript(id, cleanEditedTranscript(text))
                    messenger.show(transcriptSavedMessage)
                }
            },
    )
}
