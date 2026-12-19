package com.vayunmathur.library.rageshake

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.log.BreadcrumbBuffer
import com.vayunmathur.library.log.LogBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shake-to-report host for every app: wraps an activity's content, listens
 * for shakes (via [ShakeSensor]) and manual [RageShakeTrigger] requests,
 * captures a screenshot before opening [RageShakeDialog], persists session
 * logs on `ON_STOP`, and checks for unseen prior crashes/ANRs on launch.
 */
@Composable
fun RageShakeHost(
    onPostCrashDetected: ((promptText: String, actionLabel: String) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var showDialog by remember { mutableStateOf(false) }
    var dialogCategory by remember { mutableStateOf(RageShakeCategory.OTHER) }
    var capturedScreenshot by remember { mutableStateOf<ByteArray?>(null) }

    val openDialog: (RageShakeCategory) -> Unit = { cat ->
        if (!showDialog) {
            scope.launch {
                val png = RageShakeCollectors.captureScreenshot(activity)
                capturedScreenshot = png
                dialogCategory = cat
                showDialog = true
            }
        }
    }

    val sensor =
        remember(context) {
            ShakeSensor(context.applicationContext) { openDialog(RageShakeCategory.OTHER) }
        }

    LaunchedEffect(Unit) {
        RageShakeTrigger.requests.collect { requestedCategory ->
            openDialog(requestedCategory ?: RageShakeCategory.OTHER)
        }
    }

    val postCrashPrompt = stringResource(R.string.rageshake_post_crash_prompt)
    val postCrashAction = stringResource(R.string.rageshake_post_crash_action)
    LaunchedEffect(onPostCrashDetected) {
        if (onPostCrashDetected != null) {
            val unseen = withContext(Dispatchers.IO) { PostCrashPrompt.checkUnseenCrash(context.applicationContext) }
            if (unseen) {
                onPostCrashDetected(postCrashPrompt, postCrashAction)
            }
        }
    }

    DisposableEffect(lifecycleOwner, sensor) {
        val actName = activity?.javaClass?.simpleName ?: "Activity"
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> {
                        BreadcrumbBuffer.record("lifecycle", "$actName.onResume")
                        sensor.start()
                    }
                    Lifecycle.Event.ON_PAUSE -> {
                        BreadcrumbBuffer.record("lifecycle", "$actName.onPause")
                        sensor.stop()
                    }
                    Lifecycle.Event.ON_STOP -> {
                        val filesDir = context.applicationContext.filesDir
                        if (filesDir != null) {
                            scope.launch(Dispatchers.IO) { LogBuffer.persistSnapshot(filesDir) }
                        }
                    }
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            sensor.start()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sensor.stop()
        }
    }

    content()

    if (showDialog) {
        RageShakeDialog(
            onDismiss = {
                showDialog = false
                capturedScreenshot = null
            },
            initialCategory = dialogCategory,
            screenshotPng = capturedScreenshot,
        )
    }
}

private tailrec fun Context.findHostActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findHostActivity()
        else -> null
    }
