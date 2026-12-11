package com.vayunmathur.things.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconBluetooth
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconWidgets
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.things.R
import com.vayunmathur.things.platform.DeviceController.LinkState
import com.vayunmathur.things.platform.Sex

private val EXPANDED_GRID_MAX_WIDTH = 1040.dp
private val EXPANDED_CARD_MIN_WIDTH = 360.dp

/**
 * The landing screen. Cards are shown for every *paired* device, not just the reachable ones — a
 * body scale is powered off between weigh-ins, so hiding it whenever it sleeps would mean the app
 * looked empty almost all the time.
 *
 * Health data (hydration volume, weight, body composition) is written to Health Connect and read by
 * the Health app; this app deliberately does not display any of it. What remains here is device
 * telemetry and the scale profile inputs, which feed the body-composition calc rather than being
 * health readouts themselves.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomePage(
    bottlePaired: Boolean,
    bottleLink: LinkState,
    bottleConnectionState: String,
    tempC: Int?,
    tds: Int?,
    batteryPct: Int?,
    charging: Boolean,
    volumePct: Int?,
    lastUpdatedMillis: Long?,
    scalePaired: Boolean,
    scaleLink: LinkState,
    scaleConnectionState: String,
    scaleUserSlot: Int?,
    scaleSex: Sex,
    scaleAge: String,
    scaleHeight: String,
    scaleAthlete: Boolean,
    onScaleSexChange: (Sex) -> Unit,
    onScaleAgeChange: (String) -> Unit,
    onScaleHeightChange: (String) -> Unit,
    onScaleAthleteChange: (Boolean) -> Unit,
    onForgetBottle: () -> Unit,
    onForgetScale: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenResetConfirm: () -> Unit = {},
) {
    val addDeviceLabel = stringResource(R.string.add_device)
    val useTwoColumns = bottlePaired && scalePaired && isExpandedWidth()
    val containerMaxWidth = if (useTwoColumns) EXPANDED_GRID_MAX_WIDTH else DesktopContentMaxWidth

    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            IconButton(
                onClick = onOpenDevices,
                modifier = Modifier.semantics { contentDescription = addDeviceLabel },
            ) {
                IconWidgets(modifier = Modifier.clearAndSetSemantics {})
            }
        },
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = containerMaxWidth,
        ) {
            if (!bottlePaired && !scalePaired) {
                EmptyState(
                    title = stringResource(R.string.no_devices),
                    icon = { IconBluetooth(modifier = Modifier.clearAndSetSemantics {}) },
                    action = {
                        Button(onClick = onOpenDevices) {
                            Text(
                                stringResource(R.string.add_device),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                )
            } else if (useTwoColumns) {
                LazyVerticalGrid(
                    columns = adaptiveGridCells(minCellSize = EXPANDED_CARD_MIN_WIDTH),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "bottle_card") {
                        BottleStatusCard(
                            link = bottleLink,
                            connectionState = bottleConnectionState,
                            tempC = tempC,
                            tds = tds,
                            batteryPct = batteryPct,
                            charging = charging,
                            volumePct = volumePct,
                            lastUpdatedMillis = lastUpdatedMillis,
                            onForget = onForgetBottle,
                        )
                    }
                    item(key = "scale_card") {
                        ScaleCard(
                            link = scaleLink,
                            connectionState = scaleConnectionState,
                            userSlot = scaleUserSlot,
                            sex = scaleSex,
                            age = scaleAge,
                            height = scaleHeight,
                            athlete = scaleAthlete,
                            onSexChange = onScaleSexChange,
                            onAgeChange = onScaleAgeChange,
                            onHeightChange = onScaleHeightChange,
                            onAthleteChange = onScaleAthleteChange,
                            onForget = onForgetScale,
                            onOpenResetConfirm = onOpenResetConfirm,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (bottlePaired) {
                        item(key = "bottle_card") {
                            BottleStatusCard(
                                link = bottleLink,
                                connectionState = bottleConnectionState,
                                tempC = tempC,
                                tds = tds,
                                batteryPct = batteryPct,
                                charging = charging,
                                volumePct = volumePct,
                                lastUpdatedMillis = lastUpdatedMillis,
                                onForget = onForgetBottle,
                            )
                        }
                    }

                    if (scalePaired) {
                        item(key = "scale_card") {
                            ScaleCard(
                                link = scaleLink,
                                connectionState = scaleConnectionState,
                                userSlot = scaleUserSlot,
                                sex = scaleSex,
                                age = scaleAge,
                                height = scaleHeight,
                                athlete = scaleAthlete,
                                onSexChange = onScaleSexChange,
                                onAgeChange = onScaleAgeChange,
                                onHeightChange = onScaleHeightChange,
                                onAthleteChange = onScaleAthleteChange,
                                onForget = onForgetScale,
                                onOpenResetConfirm = onOpenResetConfirm,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LinkStatusText(
    link: LinkState,
    connectionState: String,
) {
    // The technical string is kept verbatim; only the emphasis is derived from the link state.
    Text(
        connectionState,
        style = MaterialTheme.typography.bodyMedium,
        color =
            if (link == LinkState.Connected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}
