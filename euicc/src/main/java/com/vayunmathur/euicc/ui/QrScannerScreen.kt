package com.vayunmathur.euicc.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.Route
import com.vayunmathur.euicc.platform.QrCodeAnalyzer
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconQrCode
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.PermissionWall
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "QrScannerScreen"

/**
 * Camera viewfinder for an eSIM activation code QR.
 *
 * Granted camera goes straight to the preview below (full-bleed on phones,
 * width-constrained on expanded screens); denied camera gets the shared
 * [PermissionWall] so the layout matches every other gated screen.
 */
@Composable
fun QrScannerScreen(
    backStack: NavBackStack<Route>,
    onResult: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    hasPermission =
                        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val messenger = rememberMessenger()
    val deniedMessage = stringResource(R.string.camera_permission_required)
    val requestCamera =
        rememberPermissionRequest(Manifest.permission.CAMERA) { granted ->
            hasPermission = granted
            if (!granted) messenger.show(deniedMessage)
        }

    AppScaffold(
        title = stringResource(R.string.scan_qr_title),
        onNavigateBack = { backStack.pop() },
    ) { pad ->
        if (hasPermission) {
            QrScannerGrantedBody(
                modifier = Modifier.fillMaxSize().padding(pad),
                onResult = onResult,
                onCancel = { backStack.pop() },
            )
        } else {
            QrPermissionDeniedBody(
                modifier = Modifier.fillMaxSize().padding(pad),
                onRequest = requestCamera,
                onOpenSettings = {
                    val settingsIntent =
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )
                    ExternalIntents.launch(context, settingsIntent)
                },
                onCancel = { backStack.pop() },
            )
        }
    }
}

@Composable
internal fun QrScannerGrantedBody(
    modifier: Modifier,
    onResult: (String) -> Unit,
    onCancel: () -> Unit,
    initialCameraFailed: Boolean = false,
) {
    val expanded = isExpandedWidth()
    var cameraFailed by remember { mutableStateOf(initialCameraFailed) }
    Box(modifier) {
        if (expanded) {
            DesktopMaxWidthContainer(modifier = Modifier.padding(Spacing.lg)) {
                CameraScanner(
                    onResult = onResult,
                    onCameraError = { cameraFailed = true },
                    modifier = Modifier.fillMaxSize().clip(MaterialTheme.shapes.large),
                )
            }
        } else {
            CameraScanner(
                onResult = onResult,
                onCameraError = { cameraFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (cameraFailed) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(Spacing.lg),
            ) {
                Text(
                    text = stringResource(R.string.qr_scanner_camera_error),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier =
                        Modifier
                            .padding(horizontal = Spacing.md, vertical = Spacing.sm)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        FilledTonalButton(
            onClick = onCancel,
            modifier = Modifier.align(Alignment.BottomCenter).padding(Spacing.xl),
        ) {
            Text(stringResource(R.string.cancel))
        }
    }
}

@Composable
internal fun QrPermissionDeniedBody(
    modifier: Modifier,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(modifier) {
        DesktopMaxWidthContainer {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PermissionWall(
                    title = stringResource(R.string.camera_permission_required),
                    actionLabel = stringResource(R.string.camera_permission_grant),
                    onRequest = onRequest,
                    modifier = Modifier.weight(1f),
                    rationale = stringResource(R.string.camera_permission_rationale),
                    icon = { IconQrCode() },
                    settingsLabel = stringResource(R.string.camera_permission_settings),
                    onOpenSettings = onOpenSettings,
                )
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.padding(bottom = Spacing.lg),
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    }
}

@Composable
private fun CameraScanner(
    onResult: (String) -> Unit,
    onCameraError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val viewfinderDescription = stringResource(R.string.qr_scanner_viewfinder_description)
    val latestOnResult by rememberUpdatedState(onResult)
    val latestOnCameraError by rememberUpdatedState(onCameraError)
    val previewView =
        remember {
            PreviewView(context).apply { contentDescription = viewfinderDescription }
        }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val delivered = remember { AtomicBoolean(false) }
    var boundProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var boundAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }

    DisposableEffect(lifecycleOwner) {
        onDispose {
            boundAnalysis?.clearAnalyzer()
            runCatching { boundProvider?.unbindAll() }
                .onFailure { Log.error(TAG, "failed to unbind camera provider on dispose", it) }
            executor.shutdown()
        }
    }

    LaunchedEffect(lifecycleOwner) {
        runCatching {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis =
                ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { analyzer ->
                        analyzer.setAnalyzer(
                            executor,
                            QrCodeAnalyzer { text ->
                                if (looksLikeActivationCode(text) && delivered.compareAndSet(false, true)) {
                                    ContextCompat.getMainExecutor(context).execute { latestOnResult(text) }
                                }
                            },
                        )
                    }
            boundProvider = provider
            boundAnalysis = analysis
            provider.unbindAll()
            provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                analysis,
            )
        }.onFailure { error ->
            if (error is CancellationException) throw error
            Log.error(TAG, "failed to start QR camera scanner", error)
            latestOnCameraError()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier.semantics { contentDescription = viewfinderDescription },
    )
}

/**
 * Whether [code] is worth handing to the native parser. Shared with the manual entry
 * screen so a typed code and a scanned one are held to the same standard.
 *
 * Case-insensitive `LPA:` gate (already correct), plus the structural checks the
 * native parser enforces: format `1`, non-blank SM-DP+ host with a dot, non-blank
 * `alnum|-` matching ID. A bare `lpa:` link body (no `$`) is accepted here and
 * resolved downstream - it is a deep link, not a full activation code.
 */
internal fun looksLikeActivationCode(code: String): Boolean {
    val trimmed = code.trim()
    if (trimmed.isEmpty()) return false
    // Deep link form: lpa:<anything> hands off to the download flow's parser.
    if (trimmed.startsWith("lpa:", ignoreCase = true)) return true
    if (!hasActivationStructure(trimmed)) return false
    val body = trimmed.removePrefix("LPA:").removePrefix("lpa:")
    val parts = body.split('$')
    if (parts.size < MIN_ACTIVATION_PARTS) return false
    if (parts[0].trim() != FORMAT_VERSION_1) return false
    val smdp = parts[1].trim()
    val matchingId = parts[2].trim()
    return isValidSmdp(smdp) && isValidMatchingId(matchingId)
}

private fun hasActivationStructure(trimmed: String): Boolean {
    if (trimmed.startsWith("LPA:", ignoreCase = true)) return true
    return '$' in trimmed
}

private fun isValidSmdp(smdp: String): Boolean = smdp.isNotEmpty() && '.' in smdp

private fun isValidMatchingId(matchingId: String): Boolean =
    matchingId.isNotEmpty() && matchingId.all { it.isLetterOrDigit() || it == '-' }

private const val MIN_ACTIVATION_PARTS = 3
private const val FORMAT_VERSION_1 = "1"
