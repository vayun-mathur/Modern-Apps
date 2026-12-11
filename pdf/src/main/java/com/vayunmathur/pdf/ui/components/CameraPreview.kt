@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.pdf.ui.components

import android.net.Uri
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconCamera
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.pdf.R
import java.io.File
import java.util.concurrent.Executors
import kotlin.uuid.Uuid

@Composable
fun CameraPreview(onImageCaptured: (Uri) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnImageCaptured by rememberUpdatedState(onImageCaptured)
    val previewView = remember { PreviewView(context) }
    val preview =
        remember(previewView) {
            Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        }
    val imageCapture = remember { ImageCapture.Builder().build() }
    val executor = remember { Executors.newSingleThreadExecutor() }
    var boundProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val capturePhotoDesc = stringResource(R.string.capture_photo)
    val cameraErrorMsg = stringResource(R.string.camera_error)
    val captureErrorMsg = stringResource(R.string.capture_error)

    DisposableEffect(lifecycleOwner) {
        onDispose {
            runCatching { boundProvider?.unbind(preview, imageCapture) }
            executor.shutdown()
        }
    }

    LaunchedEffect(lifecycleOwner) {
        try {
            val cameraProvider = ProcessCameraProvider.awaitInstance(context)
            boundProvider = cameraProvider
            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                imageCapture,
            )
        } catch (expected: IllegalStateException) {
            Log.error("CameraPreview", "Use case binding failed", expected)
            AppMessages.show(cameraErrorMsg)
        } catch (expected: IllegalArgumentException) {
            Log.error("CameraPreview", "Use case binding failed", expected)
            AppMessages.show(cameraErrorMsg)
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize(),
    )

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        FloatingActionButton(
            onClick = {
                val file = File(context.cacheDir, "${Uuid.random()}.jpg")
                imageCapture.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
                val outputOptions = ImageCapture.OutputFileOptions.Builder(file).build()
                val mainExecutor = ContextCompat.getMainExecutor(context)
                imageCapture.takePicture(
                    outputOptions,
                    executor,
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                            mainExecutor.execute {
                                latestOnImageCaptured(Uri.fromFile(file))
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            Log.error("CameraPreview", "Image capture failed", exception)
                            AppMessages.show(captureErrorMsg)
                        }
                    },
                )
            },
            modifier =
                Modifier
                    .padding(bottom = 32.dp)
                    .semantics { contentDescription = capturePhotoDesc },
        ) {
            IconCamera()
        }
    }
}
