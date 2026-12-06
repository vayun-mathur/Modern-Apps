package com.vayunmathur.watch.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.watch.wear.service.WatchFacesBridge

/** Watch face list destination: the published catalogue, taps open the system picker. */
@Composable
fun WatchFacesScreen() {
    val state by WatchFacesBridge.state.collectAsState()
    WatchFacesContent(
        state = state,
        onSelectFace = { component -> WatchFacesBridge.openPicker(component) },
        onOpenPicker = { WatchFacesBridge.openPicker("") },
    )
}
