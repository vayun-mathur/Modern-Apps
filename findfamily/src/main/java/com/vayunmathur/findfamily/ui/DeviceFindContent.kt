package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.domain.DeviceUwbState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconNavigationArrow
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** Stateless device-find layout for previews/tests. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceFindContent(state: DeviceUwbState, onBack: () -> Unit) {
    AppScaffold(title = stringResource(R.string.find_watch), onNavigateBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            when (state) {
                DeviceUwbState.Unavailable -> Text(
                    stringResource(R.string.uwb_unavailable_pair),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                DeviceUwbState.Searching -> Text(
                    stringResource(R.string.searching_device),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                is DeviceUwbState.Ranging -> {
                    val azFloat = state.azimuthDeg?.toFloat()
                    if (azFloat != null) {
                        val directionDesc = azimuthDirectionDescription(azFloat)
                        IconNavigationArrow(
                            modifier = Modifier
                                .size(72.dp)
                                .semantics { contentDescription = directionDesc }
                                .graphicsLayer { rotationZ = azFloat }
                                .alpha(if (state.stale) 0.4f else 1f),
                        )
                        Spacer(Modifier.height(16.dp))
                    }
                    Text(
                        "%.1f m".format(state.distanceMeters),
                        fontSize = 48.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .alpha(if (state.stale) 0.4f else 1f),
                    )
                    if (state.stale) {
                        Text(
                            stringResource(R.string.device_signal_stale),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }
        }
    }
}
