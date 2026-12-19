package com.vayunmathur.rewind.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.ScalingLazyColumn
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.rewind.R
import com.vayunmathur.rewind.data.RewindPrefs
import com.vayunmathur.rewind.data.WearRewindStore
import com.vayunmathur.rewind.service.CaptureService

sealed interface WearRoute {
    data object Home : WearRoute
}

/**
 * Watch Rewind: no controls and no phone components. Recording starts as
 * soon as the app passes the Wear initial permissions gate; the screen only
 * ever says recording is active, or that something went wrong. Proper Wear
 * Material components only.
 */
@Composable
fun WearHomeScreen(store: WearRewindStore) {
    val context = LocalContext.current
    val prefs = remember { RewindPrefs.get(context) }
    val recording by prefs.captureEnabled.collectAsState(initial = false)
    val hasMicPermission =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    LaunchedEffect(hasMicPermission) {
        if (hasMicPermission) {
            CaptureService.start(context)
        }
    }
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        item {
            Chip(
                onClick = {},
                enabled = false,
                colors = ChipDefaults.primaryChipColors(),
                icon = { IconMic() },
                label = {
                    Text(
                        stringResource(if (recording && hasMicPermission) R.string.recording_active else R.string.something_went_wrong),
                        style = MaterialTheme.typography.body1,
                    )
                },
                modifier = Modifier.padding(horizontal = com.vayunmathur.library.ui.Spacing.sm),
            )
        }
    }
}
