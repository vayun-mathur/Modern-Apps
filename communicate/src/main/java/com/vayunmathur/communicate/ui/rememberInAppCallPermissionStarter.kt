package com.vayunmathur.communicate.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.vayunmathur.communicate.data.call.inAppCallPermissions
import com.vayunmathur.library.ui.rememberMultiplePermissionRequest
import com.vayunmathur.library.ui.rememberPermissionRequest

/**
 * Contextual call-start permission gate, following [PermissionGate]'s rationale pattern without
 * gating a whole screen: the returned starter runs [start] immediately when the call's
 * permissions are already granted; otherwise it calls [onRationale] (the explanation the user
 * sees, via the messenger) and launches the shared request — voice needs RECORD_AUDIO, video
 * needs CAMERA + RECORD_AUDIO (see [inAppCallPermissions]). A granted result then runs the
 * pending [start]; a denial drops it and calls [onDenied], so the call never starts without
 * permission. Permanent denial is handled by the shared helpers, which open app settings.
 */
@Composable
internal fun rememberInAppCallPermissionStarter(
    onRationale: (video: Boolean) -> Unit,
    onDenied: (video: Boolean) -> Unit,
): (video: Boolean, start: () -> Unit) -> Unit {
    val context = LocalContext.current
    var pendingVideo by remember { mutableStateOf(false) }
    var pendingStart by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun handleResult(granted: Boolean) {
        val start = pendingStart
        val video = pendingVideo
        pendingStart = null
        if (granted) start?.invoke() else onDenied(video)
    }

    val requestAudio = rememberPermissionRequest(Manifest.permission.RECORD_AUDIO) { granted ->
        handleResult(granted)
    }
    val requestVideo = rememberMultiplePermissionRequest(
        arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
    ) { allGranted -> handleResult(allGranted) }

    return { video, start ->
        val missing = inAppCallPermissions(video).any {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (!missing) {
            start()
        } else {
            pendingVideo = video
            pendingStart = start
            onRationale(video)
            if (video) requestVideo() else requestAudio()
        }
    }
}
