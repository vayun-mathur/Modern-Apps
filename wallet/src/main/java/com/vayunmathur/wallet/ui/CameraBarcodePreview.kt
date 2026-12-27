package com.vayunmathur.wallet.ui

import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.log.Log
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.platform.BarcodeAnalyzer
import com.vayunmathur.wallet.platform.ScannedBarcode
import kotlinx.coroutines.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "CameraBarcodePreview"

/** CameraX live preview + ZXing multi-format frame analyzer for [BarcodeScannerScreen]. */
@Composable
fun CameraBarcodePreview(
    onResult: (ScannedBarcode) -> Unit,
    onCameraBound: (Camera?) -> Unit,
    onCameraError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val viewfinderDesc = stringResource(R.string.scanner_viewfinder_desc)
    val latestOnResult by rememberUpdatedState(onResult)
    val latestOnCameraBound by rememberUpdatedState(onCameraBound)
    val latestOnCameraError by rememberUpdatedState(onCameraError)
    val previewView = remember { PreviewView(context).apply { contentDescription = viewfinderDesc } }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val delivered = remember { AtomicBoolean(false) }
    var boundProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var boundAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }

    DisposableEffect(lifecycleOwner) {
        onDispose {
            boundAnalysis?.clearAnalyzer()
            runCatching { boundProvider?.unbindAll() }
                .onFailure { Log.error(TAG, "failed unbinding camera provider", it) }
            latestOnCameraBound(null)
            executor.shutdown()
        }
    }

    LaunchedEffect(lifecycleOwner) {
        runCatching {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis =
                ImageAnalysis
                    .Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { analyzer ->
                        analyzer.setAnalyzer(
                            executor,
                            BarcodeAnalyzer { scanned ->
                                if (delivered.compareAndSet(false, true)) {
                                    ContextCompat.getMainExecutor(context).execute { latestOnResult(scanned) }
                                }
                            },
                        )
                    }
            boundProvider = provider
            boundAnalysis = analysis
            provider.unbindAll()
            val camera =
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
            latestOnCameraBound(camera)
        }.onFailure { error ->
            if (error is CancellationException) throw error
            Log.error(TAG, "failed starting barcode scanner", error)
            latestOnCameraError()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier.semantics { contentDescription = viewfinderDesc },
    )
}
