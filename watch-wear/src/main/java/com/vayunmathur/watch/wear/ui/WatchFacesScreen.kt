package com.vayunmathur.watch.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.watch.wear.service.WatchFacesBridge

/** Watch face list destination: the published catalogue, taps open the system picker. */
@Composable
fun WatchFacesScreen() {
    val state by WatchFacesBridge.state.collectAsState()
    val hasLoaded by WatchFacesBridge.hasLoaded.collectAsState()
    var pickerUnavailable by rememberSaveable { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    pickerUnavailable = false
                    WatchFacesBridge.refresh()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    WatchFacesContent(
        state = state,
        hasLoaded = hasLoaded,
        pickerUnavailable = pickerUnavailable,
        onSelectFace = { component ->
            pickerUnavailable = !WatchFacesBridge.openPicker(component)
        },
        onOpenPicker = {
            pickerUnavailable = !WatchFacesBridge.openPicker("")
        },
    )
}
