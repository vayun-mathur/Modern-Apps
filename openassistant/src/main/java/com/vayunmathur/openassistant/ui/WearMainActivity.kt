package com.vayunmathur.openassistant.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.openassistant.data.WearAssistantStore
import com.vayunmathur.openassistant.domain.WearQueryEvent
import com.vayunmathur.openassistant.domain.WearQueryState
import com.vayunmathur.openassistant.platform.WearVoiceInput
import com.vayunmathur.openassistant.platform.WearVoiceOutput
import com.vayunmathur.openassistant.sync.WearLinkBridge
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * OpenAssistant watch companion entry: one voice-query screen. The watch
 * microphone feeds the system speech recognizer, the transcribed query
 * goes to the phone's OpenAssistant over the Watch conduit, and the
 * phone's answer is spoken back by the watch's text-to-speech (and
 * captioned on screen). Audio is the only input — there is no typing
 * surface — and speech is the response; the caption exists so the
 * answer is still readable when it cannot be heard.
 *
 * No Bluetooth prompt here: the Watch app owns the conduit link and its
 * permission. With the Watch app or the phone absent the bridge stays
 * `NotInstalled`/`Unavailable` and the screen says the phone is not
 * reachable instead of faking an answer.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearAssistantStore>(WearRoute.Voice) {
    // Set by the Screen while composed: starts listening once the mic
    // permission lands (the permission callback runs outside Compose).
    @Volatile
    private var startListeningWhenPermitted: (() -> Unit)? = null

    private val micPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) {
                startListeningWhenPermitted?.invoke()
            } else {
                WearAssistantStore.get().dispatch(
                    WearQueryEvent.PermissionDenied("Microphone permission is needed to ask by voice."),
                )
            }
            startListeningWhenPermitted = null
        }

    override fun createStore() = WearAssistantStore.get().also { WearLinkBridge.get(this) }

    @Composable
    override fun Screen(
        route: WearRoute,
        navigate: (WearRoute) -> Unit,
    ) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val queryState by store.queryState.collectAsState()
        val linkState by store.linkState.collectAsState()

        val voiceOutput =
            remember {
                WearVoiceOutput(
                    context,
                    object : WearVoiceOutput.Callbacks {
                        override fun onDone() = store.dispatch(WearQueryEvent.SpeechFinished)

                        override fun onError(message: String) = store.dispatch(WearQueryEvent.SpeechFailed(message))
                    },
                )
            }
        val voiceInput =
            remember {
                WearVoiceInput(
                    context,
                    object : WearVoiceInput.Callbacks {
                        override fun onPartial(text: String) = store.dispatch(WearQueryEvent.PartialReceived(text))

                        override fun onFinal(text: String) {
                            store.dispatch(WearQueryEvent.FinalReceived(text))
                            val thinking = store.queryState.value as? WearQueryState.Thinking ?: return
                            val id = UUID.randomUUID().toString()
                            scope.launch {
                                val sent = WearLinkBridge.sendQuery(context, id, thinking.query)
                                if (!sent) {
                                    store.dispatch(
                                        WearQueryEvent.SendFailed(
                                            "Phone not reachable. Check that your phone is nearby and awake.",
                                        ),
                                    )
                                }
                            }
                        }

                        override fun onError(message: String) =
                            store.dispatch(WearQueryEvent.RecognitionFailed(message))

                        override fun onUnavailable() =
                            store.dispatch(
                                WearQueryEvent.RecognitionFailed("Speech recognition is unavailable on this watch."),
                            )
                    },
                )
            }

        DisposableEffect(voiceInput, voiceOutput) {
            onDispose {
                voiceInput.stop()
                voiceOutput.shutdown()
                if (store.queryState.value is WearQueryState.Listening ||
                    store.queryState.value is WearQueryState.Speaking
                ) {
                    store.dispatch(WearQueryEvent.Reset)
                }
            }
        }

        // Speak each answer as it arrives; an engine that cannot speak
        // fails honestly and the caption keeps the answer readable.
        LaunchedEffect(queryState) {
            val speaking = queryState as? WearQueryState.Speaking ?: return@LaunchedEffect
            if (!voiceOutput.speak(speaking.answer)) {
                store.dispatch(
                    WearQueryEvent.SpeechFailed("Text-to-speech is unavailable on this watch."),
                )
            }
        }

        val startListening = {
            store.dispatch(WearQueryEvent.MicTapped)
            if (store.queryState.value is WearQueryState.Listening) {
                if (!voiceInput.isAvailable()) {
                    store.dispatch(
                        WearQueryEvent.RecognitionFailed("Speech recognition is unavailable on this watch."),
                    )
                } else {
                    voiceInput.start()
                }
            }
        }
        startListeningWhenPermitted = startListening

        WearAssistantScreen(
            state = queryState,
            linkState = linkState,
            onMicTap = {
                val current = store.queryState.value
                if (current !is WearQueryState.Listening && current !is WearQueryState.Thinking) {
                    voiceInput.stop()
                    voiceOutput.stop()
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        startListening()
                    } else {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            },
            onStopSpeakingTap = {
                voiceOutput.stop()
                store.dispatch(WearQueryEvent.SpeechFinished)
            },
        )
    }
}
