package com.vayunmathur.watch.wear.ui

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.watch.wear.service.WatchFacePushCatalogue
import com.vayunmathur.watch.wear.service.WatchFacePushInstaller
import com.vayunmathur.watch.wear.service.WatchFacesBridge

/** Watch face list destination: the published catalogue, taps open the system picker. */
@Composable
fun WatchFacesScreen() {
    val state by WatchFacesBridge.state.collectAsState()
    val pushState by WatchFacePushInstaller.state.collectAsState()
    val activity = LocalContext.current as? Activity
    WatchFacesContent(
        state = state,
        onSelectFace = { component -> WatchFacesBridge.openPicker(component) },
        onOpenPicker = { WatchFacesBridge.openPicker("") },
        pushFaces = if (pushState.supported) WatchFacePushCatalogue.faces else emptyList(),
        pushState = pushState,
        onPushFace = { face -> activity?.let { WatchFacePushInstaller.installAndActivate(it, face) } },
    )
}
