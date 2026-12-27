package com.vayunmathur.recorder.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.ExternalIntents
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Binds one recording to the stateless [RecordingDetailScreen]: owns
 * the [AudioPlayer] (prepared off the main thread on entry, paused on
 * stop, released on leave so playback always stops when the user
 * navigates away) and its position ticker.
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
    var positionMs by rememberSaveable(id) { mutableLongStateOf(0L) }
    var durationMs by remember(id) { mutableLongStateOf(0L) }
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val shareLabel = stringResource(R.string.share_recording)
    val shareFailedMessage by rememberUpdatedState(stringResource(R.string.share_failed))
    val playbackFailedMessage by rememberUpdatedState(stringResource(R.string.playback_failed))
    val permissionMessage by rememberUpdatedState(stringResource(R.string.microphone_permission_needed))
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
                        if (text.isNotBlank()) {
                            viewModel.saveTranscript(id, text)
                            messenger.show(transcriptSavedMessage)
                        } else {
                            messenger.show(noSpeechMessage)
                        }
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
            AudioPlayer(
                onCompletion = {
                    isPlaying = false
                    positionMs = 0L
                },
                onError = {
                    isPlaying = false
                    messenger.show(playbackFailedMessage)
                },
            )
        }

    val startTranscription: () -> Unit = {
        val current = recording
        if (current != null && !isTranscribing && !isRecording) {
            val file = viewModel.fileFor(current)
            if (file == null) {
                messenger.show(playbackFailedMessage)
            } else {
                player.pause()
                isPlaying = false
                liveTranscript = ""
                isTranscribing = true
                transcriber.start(file)
            }
        }
    }

    val requestMicForTranscribe =
        rememberPermissionRequest(Manifest.permission.RECORD_AUDIO) { granted ->
            if (!granted) {
                messenger.show(permissionMessage)
                return@rememberPermissionRequest
            }
            startTranscription()
        }

    // Two-pane mutual exclusion: starting a new take stops playback and transcription.
    LaunchedEffect(isRecording) {
        if (isRecording) {
            if (isPlaying) {
                player.pause()
                isPlaying = false
            }
            if (isTranscribing) {
                transcriber.destroy()
                isTranscribing = false
            }
        }
    }

    // Pause playback and stop active transcription when backgrounded.
    DisposableEffect(lifecycleOwner, id) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    if (isPlaying) {
                        player.pause()
                        isPlaying = false
                    }
                    if (isTranscribing) {
                        transcriber.destroy()
                        isTranscribing = false
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Release on leave (stop on leave).
    DisposableEffect(id) {
        onDispose {
            player.release()
            transcriber.destroy()
        }
    }
    LaunchedEffect(recording?.id, recording?.fileName) {
        val current = recording ?: return@LaunchedEffect
        isPlaying = false
        val file = viewModel.fileFor(current)
        val prepared =
            if (file != null) {
                withContext(Dispatchers.IO) { player.prepare(file) }
            } else {
                false
            }
        if (prepared) {
            val resolvedDuration = player.durationMs.toLong().takeIf { it > 0 } ?: current.durationMs
            durationMs = resolvedDuration
            val restoredPosition = positionMs.coerceIn(0L, resolvedDuration.coerceAtLeast(0L))
            positionMs = restoredPosition
            if (restoredPosition > 0L) {
                player.seekTo(restoredPosition.toInt())
            }
        } else {
            durationMs = 0L
            positionMs = 0L
            messenger.show(playbackFailedMessage)
        }
    }
    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            positionMs = player.positionMs.toLong()
            delay(POLL_INTERVAL_MS)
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
                isRecording = isRecording,
            ),
        actions =
            object : RecordingDetailActions {
                override fun back() = backStack.pop()

                override fun togglePlayback() {
                    if (isRecording || isTranscribing) return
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
                    if (isRecording || isTranscribing) return
                    val clamped = targetMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
                    player.seekTo(clamped.toInt())
                    positionMs = clamped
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
                    val file = viewModel.fileFor(current)
                    val intent = if (file != null) shareRecordingIntent(context, current, file) else null
                    if (intent == null) {
                        messenger.show(shareFailedMessage)
                        return
                    }
                    ExternalIntents.launch(
                        context = context,
                        intent = Intent.createChooser(intent, shareLabel),
                        failureMessage = shareFailedMessage,
                    )
                }

                override fun transcribe() {
                    if (recording == null || isTranscribing || isRecording) return
                    // API 33+ RecognitionService bypasses RECORD_AUDIO when EXTRA_AUDIO_SOURCE is supplied;
                    // API 31-32 preflight still checks RECORD_AUDIO before dispatching to the service.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        startTranscription()
                    } else {
                        requestMicForTranscribe()
                    }
                }

                override fun saveTranscript(text: String) {
                    viewModel.saveTranscript(id, cleanEditedTranscript(text))
                    messenger.show(transcriptSavedMessage)
                }
            },
    )
}

private const val POLL_INTERVAL_MS = 250L
