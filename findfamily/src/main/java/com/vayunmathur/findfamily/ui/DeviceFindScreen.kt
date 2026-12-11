package com.vayunmathur.findfamily.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.domain.DeviceUwbSmoothing
import com.vayunmathur.findfamily.platform.AndroidDeviceUwbRanger
import com.vayunmathur.findfamily.platform.UwbSessionManager
import com.vayunmathur.findfamily.sync.DeviceUwbCoordinator
import com.vayunmathur.findfamily.sync.WearFindFamilySync
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.delay

/** Live UWB finding of the owner's paired watch. Device-only; no member is ever ranged from here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceFindScreen(backStack: NavBackStack<Route>) {
    val context = LocalContext.current
    val samples by DeviceUwbCoordinator.samples.collectAsState()
    val uwbError by DeviceUwbCoordinator.error.collectAsState()
    val hardwareAvailable = UwbSessionManager.isAvailable(context)
    var hasRangingPermission by remember {
        mutableStateOf(AndroidDeviceUwbRanger.hasRangingPermission(context))
    }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    val requestRangingPermission = rememberPermissionRequest(
        AndroidDeviceUwbRanger.RANGING_PERMISSION,
    ) { granted ->
        hasRangingPermission = granted
        permissionDenied = !granted
    }

    LaunchedEffect(hasRangingPermission) {
        if (DeviceUwbCoordinator.ranger === AndroidDeviceUwbRanger && hardwareAvailable && !hasRangingPermission) {
            if (!permissionRequested) {
                permissionRequested = true
                requestRangingPermission()
            }
        } else if (DeviceUwbCoordinator.isAvailable(context)) {
            WearFindFamilySync.get(context).startFindingWatch()
        }
    }

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (DeviceUwbCoordinator.hasActiveSession()) {
                WearFindFamilySync.get(context).stopFindingWatch()
            } else {
                DeviceUwbCoordinator.stopLocal()
            }
        }
    }

    val awaitingPermission =
        DeviceUwbCoordinator.ranger === AndroidDeviceUwbRanger &&
            hardwareAvailable &&
            !hasRangingPermission &&
            !permissionDenied
    val available = uwbError == null && (awaitingPermission || DeviceUwbCoordinator.isAvailable(context))
    val state = DeviceUwbSmoothing.state(samples, nowMillis, available)
    DeviceFindContent(state = state, onBack = { backStack.pop() })
}
