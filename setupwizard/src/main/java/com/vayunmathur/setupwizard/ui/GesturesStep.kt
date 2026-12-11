package com.vayunmathur.setupwizard.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.setupwizard.R
import com.vayunmathur.setupwizard.Route
import com.vayunmathur.setupwizard.platform.SetupIntents

private const val TAG = "GesturesStep"

@Composable
internal fun GesturesStep(onDone: (Route) -> Unit) {
    val unavailableMessage = stringResource(R.string.gesture_tutorial_unavailable)
    val tutorial = remember { SetupIntents.gestureTutorial() }
    val launcher =
        rememberLauncherForActivityResult(StartActivityForResult()) {
            if (it.resultCode != Activity.RESULT_CANCELED) onDone(Route.Gestures)
        }
    GesturesScreen(
        onTryIt = {
            try {
                launcher.launch(tutorial)
            } catch (e: ActivityNotFoundException) {
                Log.status(TAG, "no gesture tutorial on this image", e)
                AppMessages.show(unavailableMessage)
                onDone(Route.Gestures)
            } catch (e: SecurityException) {
                Log.status(TAG, "gesture tutorial refused on this image", e)
                AppMessages.show(unavailableMessage)
                onDone(Route.Gestures)
            }
        },
        onSkip = { onDone(Route.Gestures) },
    )
}
