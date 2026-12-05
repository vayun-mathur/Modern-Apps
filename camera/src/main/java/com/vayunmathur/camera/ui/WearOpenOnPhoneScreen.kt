package com.vayunmathur.camera.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.Text
import com.vayunmathur.camera.R
import com.vayunmathur.camera.sync.WearLinkBridge

/**
 * The watch's only screen while the phone Camera app is not open: one
 * centred filled button (watch design rule: filled buttons only, on the
 * Wear Material themed background the shell provides). Tapping it sends
 * the conduit open-on-phone handoff; the phone launches Camera, reports
 * `phoneOpen`, and the watch routes to the viewfinder.
 */
@Composable
fun WearOpenOnPhoneScreen() {
    val context = LocalContext.current
    WearOpenOnPhoneContent(onOpenOnPhone = { WearLinkBridge.openOnPhone(context) })
}

/** Stateless open-on-phone screen: the tap sink is a parameter for previews. */
@Composable
internal fun WearOpenOnPhoneContent(onOpenOnPhone: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Button(onClick = onOpenOnPhone) {
            Text(stringResource(R.string.wear_open_in_phone))
        }
    }
}
