package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.domain.DeviceUwbSmoothing
import com.vayunmathur.findfamily.domain.DeviceUwbState
import com.vayunmathur.findfamily.sync.DeviceUwbCoordinator
import com.vayunmathur.findfamily.sync.WearFindFamilySync
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconNavigationArrow
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.launch

/** Live UWB finding of the owner's paired watch. Device-only; no member is ever ranged from here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceFindScreen(backStack: NavBackStack<Route>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val samples by DeviceUwbCoordinator.samples.collectAsState()
    val available = DeviceUwbCoordinator.isAvailable(context)
    LaunchedEffect(Unit) {
        scope.launch { WearFindFamilySync.get(context).startFindingWatch() }
    }
    DisposableEffect(Unit) {
        onDispose { DeviceUwbCoordinator.stopLocal() }
    }
    val state = DeviceUwbSmoothing.state(samples, System.currentTimeMillis(), available)
    DeviceFindContent(state = state, onBack = { backStack.pop() })
}
