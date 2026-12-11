package com.vayunmathur.astronomy.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.vayunmathur.astronomy.R
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import com.vayunmathur.library.log.Log as MaLog

private const val TAG = "CameraBackground"

/**
 * Live back-camera preview meant to sit behind the (transparent) sky canvas as an
 * AR overlay. Requests CAMERA permission on first show; if the user denies it or
 * binding fails, [onUnavailable] is invoked so the caller can flip its camera toggle
 * back off. The camera is bound only while composed and STARTED, so pausing or
 * removing this composable releases it.
 */
@Composable
fun CameraBackground(
    modifier: Modifier = Modifier,
    onUnavailable: () -> Unit,
) {
    val context = LocalContext.current
    val currentOnUnavailable by rememberUpdatedState(onUnavailable)
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val hasNow =
                        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED
                    if (granted && !hasNow) {
                        granted = false
                        currentOnUnavailable()
                    } else if (!granted && hasNow) {
                        granted = true
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val requestCamera =
        rememberPermissionRequest(Manifest.permission.CAMERA) { ok ->
            granted = ok
            if (!ok) currentOnUnavailable()
        }
    LaunchedEffect(Unit) {
        if (!granted) requestCamera()
    }

    if (!granted) return

    val surfaceRequest = remember { MutableStateFlow<SurfaceRequest?>(null) }
    val surfaceReqState by surfaceRequest.collectAsState()
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var provider: ProcessCameraProvider? = null
            var manualOwner: ManualLifecycleOwner? = null
            try {
                provider = ProcessCameraProvider.awaitInstance(context)
                provider.unbindAll()
                val preview = Preview.Builder().build()
                preview.setSurfaceProvider { req -> surfaceRequest.value = req }
                val owner = ManualLifecycleOwner()
                owner.start()
                manualOwner = owner
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                awaitCancellation()
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                MaLog.error(TAG, "Failed to bind AR camera preview", expected)
                AppMessages.show(context.getString(R.string.camera_unavailable))
                currentOnUnavailable()
            } finally {
                runCatching { manualOwner?.destroy() }
                    .onFailure { MaLog.debug(TAG, "Failed to destroy camera lifecycle owner", it) }
                runCatching { provider?.unbindAll() }
                    .onFailure { MaLog.debug(TAG, "Failed to unbind camera provider", it) }
                surfaceRequest.value = null
            }
        }
    }

    surfaceReqState?.let { req ->
        CameraXViewfinder(surfaceRequest = req, modifier = modifier.fillMaxSize())
    }
}

private class ManualLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    fun start() {
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
