package com.vayunmathur.todo.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.todo.R

/**
 * Mic button that hands off to the user's speech recognizer (e.g. the offline Speech app)
 * and returns the transcript; hidden when no recognizer is installed.
 */
@Composable
fun VoiceInputButton(onResult: (String) -> Unit, forceVisible: Boolean = false) {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val unavailableMsg = stringResource(R.string.voice_input_unavailable)
    val intent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    }
    val available = remember(context) { intent.resolveActivity(context.packageManager) != null }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(onResult)
    }
    if (!available && !forceVisible) return
    val label = stringResource(R.string.voice_input)
    IconButton(
        onClick = {
            try {
                launcher.launch(intent)
            } catch (e: ActivityNotFoundException) {
                Log.error(TAG, "speech recognizer activity not found", e)
                messenger.show(unavailableMsg)
            }
        },
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        IconMic()
    }
}

private const val TAG = "VoiceInputButton"
