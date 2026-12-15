package com.vayunmathur.library.rageshake

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shake-to-report host for every app: wraps an activity's content, samples
 * the accelerometer only while the activity is resumed, and on a recognised
 * shake (see `ShakePatternDetector` in `:library:log`) raises the rageshake
 * dialog.
 *
 * The report is always a saved file, never a network call — apps without
 * the INTERNET permission get the identical flow to apps that have it. The
 * dialog's Save button opens the system document picker; the resulting
 * `rageshake.zip` (device/app info, the user's description, recent app
 * logs, and any persisted crash reports) is the user's to upload at
 * [RageShake.UPLOAD_URL].
 *
 * Installed only by the shared activity shell (`MaActivity` in
 * `:library:ui`, which is this module's only consumer); app modules never
 * depend on this library and never name its types. Devices with no
 * accelerometer simply never trigger it.
 */
@Composable
fun RageShakeHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showDialog by remember { mutableStateOf(false) }

    val sensor =
        remember(context) {
            ShakeSensor(context.applicationContext) { showDialog = true }
        }
    DisposableEffect(lifecycleOwner, sensor) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> sensor.start()
                    Lifecycle.Event.ON_PAUSE -> sensor.stop()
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
        RageShakeDialog(onDismiss = { showDialog = false })
    }
}

@Composable
fun RageShakeDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var description by rememberSaveable { mutableStateOf("") }
    var savedName by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by rememberSaveable { mutableStateOf(false) }
    // The description the in-flight document-picker request must write; the
    // field can change while the picker is up, so snapshot it at launch.
    var pendingDescription by rememberSaveable { mutableStateOf("") }
    var pendingName by rememberSaveable { mutableStateOf("") }

    val saveLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip"),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val appContext = context.applicationContext
            val text = pendingDescription
            scope.launch {
                val ok =
                    withContext(Dispatchers.IO) {
                        RageShake.writeReportTo(appContext, uri, text)
                    }
                if (ok) {
                    savedName = pendingName
                    failed = false
                } else {
                    failed = true
                }
            }
        }

    val saved = savedName
    val title = stringResource(R.string.rageshake_title)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { paneTitle = title },
        title = { Text(stringResource(R.string.rageshake_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                when {
                    saved != null -> {
                        Text(stringResource(R.string.rageshake_saved, saved))
                        Text(stringResource(R.string.rageshake_upload_at, RageShake.UPLOAD_URL))
                    }
                    failed -> Text(stringResource(R.string.rageshake_failed))
                    else -> {
                        Text(stringResource(R.string.rageshake_body))
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.rageshake_description_label)) },
                            minLines = 3,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (saved != null) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.rageshake_done)) }
            } else {
                TextButton(
                    onClick = {
                        pendingDescription = description
                        pendingName = RageShake.suggestedFileName()
                        failed = false
                        saveLauncher.launch(pendingName)
                    },
                ) { Text(stringResource(R.string.rageshake_save)) }
            }
        },
        dismissButton = {
            if (saved == null) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.rageshake_cancel)) }
            }
        },
    )
}
