package com.vayunmathur.wallet.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.camera.core.Camera
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFlashOff
import com.vayunmathur.library.ui.IconFlashOn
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
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.platform.ScannedBarcode

/**
 * Multi-format barcode & IATA BCBP boarding-pass scanner backed by CameraX + ZXing,
 * with flashlight toggle, permission wall, and a manual "Paste code" fallback.
 */
@Composable
fun BarcodeScannerScreen(
    onNavigateBack: () -> Unit,
    onResult: (ScannedBarcode) -> Unit,
    onPasteCode: () -> Unit,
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
    val deniedMessage = stringResource(R.string.scanner_permission_title)
    val requestCamera =
        rememberPermissionRequest(Manifest.permission.CAMERA) { granted ->
            hasPermission = granted
            if (!granted) messenger.show(deniedMessage)
        }
    var torchOn by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    val torchDesc = stringResource(R.string.scanner_torch_toggle)

    AppScaffold(
        title = stringResource(R.string.scanner_title),
        onNavigateBack = onNavigateBack,
        actions = {
            if (hasPermission && boundCamera?.cameraInfo?.hasFlashUnit() == true) {
                IconButton(
                    onClick = {
                        torchOn = !torchOn
                        boundCamera?.cameraControl?.enableTorch(torchOn)
                    },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = torchDesc },
                ) { if (torchOn) IconFlashOn() else IconFlashOff() }
            }
        },
    ) { pad ->
        if (hasPermission) {
            BarcodeScannerGrantedBody(
                modifier = Modifier.fillMaxSize().padding(pad),
                onResult = onResult,
                onCameraBound = { boundCamera = it },
                onPasteCode = onPasteCode,
                onCancel = onNavigateBack,
            )
        } else {
            BarcodePermissionDeniedBody(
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
                onPasteCode = onPasteCode,
                onCancel = onNavigateBack,
            )
        }
    }
}

/** Stateless viewfinder layout for previews and screenshot tests (no live camera). */
@Composable
internal fun BarcodeScannerPreviewBody(
    showCameraError: Boolean = false,
    showPermissionDenied: Boolean = false,
) {
    AppScaffold(title = stringResource(R.string.scanner_title), onNavigateBack = {}) { pad ->
        if (showPermissionDenied) {
            BarcodePermissionDeniedBody(
                modifier = Modifier.fillMaxSize().padding(pad),
                onRequest = {},
                onOpenSettings = {},
                onPasteCode = {},
                onCancel = {},
            )
        } else {
            Box(Modifier.fillMaxSize().padding(pad).background(Color.Black)) {
                ScannerOverlay(cameraFailed = showCameraError, onPasteCode = {}, onCancel = {})
            }
        }
    }
}

@Composable
private fun BarcodeScannerGrantedBody(
    modifier: Modifier,
    onResult: (ScannedBarcode) -> Unit,
    onCameraBound: (Camera?) -> Unit,
    onPasteCode: () -> Unit,
    onCancel: () -> Unit,
) {
    val expanded = isExpandedWidth()
    var cameraFailed by remember { mutableStateOf(false) }
    Box(modifier) {
        if (expanded) {
            DesktopMaxWidthContainer(modifier = Modifier.padding(Spacing.lg)) {
                CameraBarcodePreview(
                    onResult = onResult,
                    onCameraBound = onCameraBound,
                    onCameraError = { cameraFailed = true },
                    modifier = Modifier.fillMaxSize().clip(MaterialTheme.shapes.large),
                )
            }
        } else {
            CameraBarcodePreview(
                onResult = onResult,
                onCameraBound = onCameraBound,
                onCameraError = { cameraFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
        ScannerOverlay(cameraFailed = cameraFailed, onPasteCode = onPasteCode, onCancel = onCancel)
    }
}

@Composable
private fun ScannerOverlay(
    cameraFailed: Boolean,
    onPasteCode: () -> Unit,
    onCancel: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Box(
            modifier =
                Modifier
                    .align(Alignment.Center)
                    .size(width = 260.dp, height = 180.dp)
                    .border(2.dp, Color.White, RoundedCornerShape(16.dp)),
        )
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.align(Alignment.TopCenter).padding(Spacing.lg),
        ) {
            Text(
                text =
                    if (cameraFailed) {
                        stringResource(
                            R.string.scanner_camera_error,
                        )
                    } else {
                        stringResource(R.string.scanner_hint)
                    },
                color = if (cameraFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).padding(Spacing.xl),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalButton(onClick = onPasteCode) { Text(stringResource(R.string.scanner_paste_action)) }
            FilledTonalButton(onClick = onCancel) { Text(stringResource(R.string.pass_cancel)) }
        }
    }
}

@Composable
private fun BarcodePermissionDeniedBody(
    modifier: Modifier,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    onPasteCode: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(modifier) {
        DesktopMaxWidthContainer {
            Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                PermissionWall(
                    title = stringResource(R.string.scanner_permission_title),
                    actionLabel = stringResource(R.string.scanner_permission_grant),
                    onRequest = onRequest,
                    modifier = Modifier.weight(1f),
                    rationale = stringResource(R.string.scanner_permission_rationale),
                    icon = { IconQrCode() },
                    settingsLabel = stringResource(R.string.scanner_permission_settings),
                    onOpenSettings = onOpenSettings,
                )
                Row(
                    modifier = Modifier.padding(bottom = Spacing.lg),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FilledTonalButton(onClick = onPasteCode) { Text(stringResource(R.string.scanner_paste_action)) }
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.pass_cancel)) }
                }
            }
        }
    }
}
