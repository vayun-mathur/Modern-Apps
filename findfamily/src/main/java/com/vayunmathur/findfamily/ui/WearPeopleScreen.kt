package com.vayunmathur.findfamily.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.vayunmathur.findfamily.data.WearFindFamilyStore
import com.vayunmathur.findfamily.domain.DeviceUwbSmoothing
import com.vayunmathur.findfamily.platform.AndroidDeviceUwbRanger
import com.vayunmathur.findfamily.platform.RingController
import com.vayunmathur.findfamily.platform.UwbSessionManager
import com.vayunmathur.findfamily.sync.DeviceUwbCoordinator
import com.vayunmathur.findfamily.sync.WatchLocationPublisher
import com.vayunmathur.findfamily.sync.WearLinkBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * People home: EVERY person in the phone circle, most recently updated
 * first, with place, distance/direction from you, last-update age,
 * battery and motion — from the local snapshot (offline-safe, stale
 * labelled). Actions ask the phone; nothing here claims a phone change.
 */
@Composable
fun WearPeopleScreen(
    store: WearFindFamilyStore,
    onOpenPerson: (Long) -> Unit,
    onOpenMap: () -> Unit,
) {
    val snapshot by store.snapshot.collectAsState()
    val connected by store.connected.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ringing by RingController.ringing.collectAsState()
    val uwbSamples by DeviceUwbCoordinator.samples.collectAsState()
    val uwbActive by DeviceUwbCoordinator.active.collectAsState()
    val uwbError by DeviceUwbCoordinator.error.collectAsState()

    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var hasRangingPermission by remember {
        mutableStateOf(AndroidDeviceUwbRanger.hasRangingPermission(context))
    }
    var rangingPermissionDenied by rememberSaveable { mutableStateOf(false) }

    val watchPermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            hasLocationPermission = true
            WatchLocationPublisher.publishNow(context, force = true)
        }
    }
    val rangingPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasRangingPermission = granted
        rangingPermissionDenied = !granted
        if (granted) {
            scope.launch { WearLinkBridge.startFindingPhone(context) }
        }
    }

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(uwbActive, uwbSamples.isNotEmpty()) {
        nowMillis = System.currentTimeMillis()
        if (!uwbActive && uwbSamples.isEmpty()) return@LaunchedEffect
        while (true) {
            delay(1_000L)
            nowMillis = System.currentTimeMillis()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (DeviceUwbCoordinator.hasActiveSession()) {
                WearLinkBridge.stopFindingPhone(context)
            }
        }
    }

    val hardwareUwbAvailable = UwbSessionManager.isAvailable(context)
    val uwbAvailable = uwbError == null && !rangingPermissionDenied && (
        if (DeviceUwbCoordinator.ranger === AndroidDeviceUwbRanger) {
            hardwareUwbAvailable
        } else {
            DeviceUwbCoordinator.isAvailable(context)
        }
    )
    val uwbState = DeviceUwbSmoothing.state(uwbSamples, nowMillis, uwbAvailable)

    WearPeopleContent(
        snapshot = snapshot,
        connected = connected,
        nowMillis = nowMillis,
        onOpenPerson = onOpenPerson,
        onOpenMap = onOpenMap,
        onStopSharing = { WearLinkBridge.stopSharingNow(context) },
        onRingPhone = { WearLinkBridge.ringPhone(context) },
        ringing = ringing,
        onStopRinging = { RingController.stop(context) },
        onFindPhone = {
            if (DeviceUwbCoordinator.ranger === AndroidDeviceUwbRanger && hardwareUwbAvailable && !hasRangingPermission) {
                rangingPermissionLauncher.launch(AndroidDeviceUwbRanger.RANGING_PERMISSION)
                true
            } else {
                WearLinkBridge.startFindingPhone(context)
            }
        },
        uwbState = uwbState,
        uwbActive = uwbActive,
        onStopFindingPhone = { WearLinkBridge.stopFindingPhone(context) },
        showLocationPermissionPrompt = !hasLocationPermission,
        onRequestLocationPermission = {
            val missing = missingWatchPermissions(context)
            if (missing.isNotEmpty()) {
                watchPermissionsLauncher.launch(missing.toTypedArray())
            }
        },
    )
}
