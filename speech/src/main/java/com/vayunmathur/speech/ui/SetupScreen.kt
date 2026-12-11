package com.vayunmathur.speech.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.SnackbarDuration
import com.vayunmathur.library.ui.SnackbarHostState
import com.vayunmathur.library.ui.SnackbarResult
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.LocalSnackbarHostState
import com.vayunmathur.speech.R
import com.vayunmathur.speech.domain.SupertonicVoices
import com.vayunmathur.speech.platform.SupertonicBundle
import com.vayunmathur.speech.platform.WhisperModel
import com.vayunmathur.speech.service.WhisperRecognitionService

private const val SETUP_TAG = "SpeechSetup"
private const val ACTION_TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"

/** Reads the device state and binds it to the stateless [SpeechSetupScreen]. */
@Composable
internal fun SetupScreen() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) refresh++
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbarHostState) {
        AppMessages.messages.collect { message ->
            val result =
                snackbarHostState.showSnackbar(
                    message = message.text,
                    actionLabel = message.actionLabel,
                    duration =
                        when (message.duration) {
                            AppMessages.Duration.Short -> SnackbarDuration.Short
                            AppMessages.Duration.Long -> SnackbarDuration.Long
                            AppMessages.Duration.Indefinite -> SnackbarDuration.Indefinite
                        },
                )
            if (result == SnackbarResult.ActionPerformed) message.onAction?.invoke()
        }
    }

    // Recompute status whenever [refresh] changes (bumped when returning from settings).
    val isDefault =
        remember(refresh) {
            val current = Settings.Secure.getString(context.contentResolver, "voice_recognition_service")
            val mine = ComponentName(context, WhisperRecognitionService::class.java).flattenToString()
            current != null &&
                ComponentName.unflattenFromString(current) == ComponentName.unflattenFromString(mine)
        }
    val hasMic =
        remember(refresh) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        }
    val modelReady = remember(refresh) { WhisperModel.isReady(context) }

    val ttsVoices =
        remember {
            SupertonicVoices.ALL.map { language ->
                TtsVoiceUiState(
                    code = language.code,
                    bcp47 = language.bcp47,
                    nativeName = language.nativeName,
                    englishName = language.englishName,
                )
            }
        }
    val ttsModelReady = remember(refresh) { SupertonicBundle.isPresent(context) }
    val isTtsDefault =
        remember(refresh) {
            Settings.Secure.getString(context.contentResolver, "tts_default_synth") == context.packageName
        }

    val launchMicRequest =
        rememberPermissionRequest(
            Manifest.permission.RECORD_AUDIO,
        ) { refresh++ }

    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
        // Step 1 is settled by the gate above: by the time SetupScreen composes the
        // microphone is granted, so the card always renders done and the button is
        // gone. The step stays visible as a record, not an action.
        SpeechSetupScreen(
            state =
                SpeechSetupUiState(
                    modelReady = modelReady,
                    hasMic = hasMic,
                    isRecognizerDefault = isDefault,
                    ttsModelReady = ttsModelReady,
                    isTtsDefault = isTtsDefault,
                    ttsVoices = ttsVoices,
                    currentTestLang = SupertonicVoices.DEFAULT.code,
                ),
            actions =
                object : SpeechSetupActions {
                    override fun requestMicPermission() = launchMicRequest()

                    override fun openVoiceInputSettings() {
                        val candidates =
                            listOf(
                                Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                Intent(Settings.ACTION_LOCALE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        launchFirstSettingsIntent(
                            context = context,
                            candidates = candidates,
                            failureMessage = context.getString(R.string.status_settings_unavailable),
                        )
                        refresh++
                    }

                    override fun openTtsSettings() {
                        val candidates =
                            listOf(
                                Intent(ACTION_TTS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        launchFirstSettingsIntent(
                            context = context,
                            candidates = candidates,
                            failureMessage = context.getString(R.string.status_settings_unavailable),
                        )
                        refresh++
                    }

                    override fun refresh() {
                        refresh++
                    }
                },
        )
    }
}

/**
 * Tries each settings intent in priority order and delegates the final fallback to
 * [ExternalIntents.launch] so an unresolvable or denied settings screen surfaces feedback via
 * [AppMessages] instead of crashing or failing silently.
 */
internal fun launchFirstSettingsIntent(
    context: Context,
    candidates: List<Intent>,
    failureMessage: String,
): Boolean {
    if (candidates.isEmpty()) return false
    for (index in 0 until candidates.lastIndex) {
        val intent = candidates[index]
        val started =
            try {
                context.startActivity(intent)
                true
            } catch (e: ActivityNotFoundException) {
                Log.status(SETUP_TAG, "settings activity unavailable for ${intent.action}", e)
                false
            } catch (e: SecurityException) {
                Log.status(SETUP_TAG, "settings activity denied for ${intent.action}", e)
                false
            }
        if (started) return true
    }
    return ExternalIntents.launch(context, candidates.last(), failureMessage)
}
