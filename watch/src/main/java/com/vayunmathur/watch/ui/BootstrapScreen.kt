package com.vayunmathur.watch.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.watch.platform.bootstrap.AdbDiscovery
import com.vayunmathur.watch.platform.bootstrap.AdbTls
import com.vayunmathur.watch.platform.bootstrap.BootstrapProgress
import com.vayunmathur.watch.platform.bootstrap.BootstrapRunner
import com.vayunmathur.watch.platform.bootstrap.BootstrapStep
import com.vayunmathur.watch.platform.bootstrap.DiscoveredAdbService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Stateful host for the single-step Wi-Fi watch setup screen: scans mDNS on
 * button tap, lets the user pick their watch from a dropdown and enter its
 * pairing code, then pairs, automatically discovers the watch's wireless ADB
 * connect port on that IP, installs the watch conduit and App Store, forces
 * an immediate [ConduitService.reconnect], and invokes [onSetupComplete].
 */
@Composable
fun BootstrapScreen(onSetupComplete: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<BootstrapProgress?>(null) }
    var pairingServices by remember { mutableStateOf<List<DiscoveredAdbService>>(emptyList()) }
    var selectedPairing by remember { mutableStateOf<DiscoveredAdbService?>(null) }
    var pairingCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val discovery =
        remember(context) {
            AdbDiscovery(context) { services ->
                pairingServices = services
                if (selectedPairing == null && services.size == 1) {
                    selectedPairing = services.first()
                }
            }
        }

    val scanPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results.values.all { it }) discovery.startPairingScan()
        }

    fun triggerScan() {
        val missing = missingScanPermissions(context)
        if (missing.isEmpty()) {
            discovery.startPairingScan()
        } else {
            scanPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    DisposableEffect(context) {
        onDispose { discovery.stop() }
    }

    val pairTarget = selectedPairing
    BootstrapContent(
        progress = progress,
        pairingServices = pairingServices,
        selectedPairing = selectedPairing,
        onScanPairing = { triggerScan() },
        onSelectPairing = { selectedPairing = it },
        pairingCode = pairingCode,
        canPairAndInstall = !busy && pairTarget != null && pairingCode.length == PAIRING_CODE_DIGITS,
        onPairingCodeChange = { pairingCode = it.filter { character -> character.isDigit() } },
        onPairAndInstall = {
            if (!busy && pairTarget != null && pairingCode.length == PAIRING_CODE_DIGITS) {
                scope.launch {
                    busy = true
                    val cachedPort = discovery.cachedConnectPort(pairTarget.host)
                    discovery.stop()
                    val succeeded =
                        runPairAndInstall(
                            context = context,
                            target = pairTarget,
                            pairingCode = pairingCode,
                            cachedConnectPort = cachedPort,
                            onProgress = { progress = it },
                        )
                    busy = false
                    if (succeeded) {
                        onSetupComplete()
                    }
                }
            }
        },
    )
}

private suspend fun runPairAndInstall(
    context: Context,
    target: DiscoveredAdbService,
    pairingCode: String,
    cachedConnectPort: Int?,
    onProgress: (BootstrapProgress) -> Unit,
): Boolean {
    onProgress(BootstrapProgress(BootstrapStep.PAIRING, target.label))
    val pairFailure =
        runCatching {
            withContext(Dispatchers.IO) {
                AdbTls.pair(context, target.host, target.port, pairingCode)
            }
        }.exceptionOrNull()
    if (pairFailure != null) {
        Log.error(TAG, "pairing failed", pairFailure)
        onProgress(
            BootstrapProgress(
                BootstrapStep.FAILED,
                pairFailure.message ?: pairFailure.javaClass.simpleName,
            ),
        )
        return false
    }
    Log.status(TAG, "pairing succeeded with ${target.host}:${target.port}")
    onProgress(BootstrapProgress(BootstrapStep.PAIRED, target.host))
    val connectPort = cachedConnectPort ?: AdbDiscovery.findConnectPort(context, target.host)
    if (connectPort == null) {
        onProgress(
            BootstrapProgress(
                BootstrapStep.FAILED,
                "Could not find wireless ADB port for ${target.host}; keep Wireless debugging on",
            ),
        )
        return false
    }
    onProgress(BootstrapProgress(BootstrapStep.CONNECTING, "${target.host}:$connectPort"))
    return runCatching {
        val transport =
            withContext(Dispatchers.IO) {
                AdbTls.connect(context, target.host, connectPort)
            }
        BootstrapRunner.run(context, transport, onProgress)
    }.onFailure { failure ->
        Log.error(TAG, "connect failed", failure)
        onProgress(
            BootstrapProgress(
                BootstrapStep.FAILED,
                failure.message ?: failure.javaClass.simpleName,
            ),
        )
    }.getOrDefault(false)
}

private fun missingScanPermissions(context: Context): List<String> =
    buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            add(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }.filter { permission ->
        ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
    }

private const val TAG = "Bootstrap"
private const val PAIRING_CODE_DIGITS = 6
