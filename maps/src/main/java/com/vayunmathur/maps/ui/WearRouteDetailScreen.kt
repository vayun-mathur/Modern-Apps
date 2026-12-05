package com.vayunmathur.maps.ui
import com.vayunmathur.maps.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.library.ui.IconMobileArrowRight
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.wearlink.wearDeleteItem

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.maps.R
import com.vayunmathur.maps.data.WearMapsStore

/** Route detail page: next maneuver plus the phone's maneuver list, or the no-route honesty. */
@Composable
fun WearRouteDetailScreen(
    store: WearMapsStore,
    onBack: () -> Unit,
) {
    val route by store.route.collectAsState()
    WearRouteDetailContent(route = route, onBack = onBack)
}

/** Stateless route detail behind [WearRouteDetailScreen]: route is a parameter for previews. */
@Composable
internal fun WearRouteDetailContent(route: com.vayunmathur.library.wearlink.maps.WearRouteState?, onBack: () -> Unit) {
    val listState = rememberScalingLazyListState()
    val context = LocalContext.current

    val scope = rememberCoroutineScope()

    ScalingLazyColumn(state = listState) {
        item {
            Text(
                stringResource(R.string.wear_maneuvers),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        val current = route
        if (current?.active != true) {
            item {
                Text(
                    stringResource(R.string.wear_no_route),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            if (current.destinationName.isNotBlank()) {
                item {
                    Text(
                        current.destinationName,
                        style = MaterialTheme.typography.title3,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            }
            items(current.maneuvers) { maneuver ->
                Chip(
                    onClick = {}, enabled = false,
                    label = { Text(maneuver.text.ifBlank { maneuver.kind }, maxLines = 2) },
                    secondaryLabel = { Text("${maneuver.distanceFromStartM} m", maxLines = 1) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
        wearOpenOnPhoneItem(onClick = { scope.launch { WearLinkBridge.get(context).sendMessage("/maps/open-on-phone", ByteArray(0)) } }, icon = { IconMobileArrowRight(tint = androidx.compose.ui.graphics.Color.White) })
    }
}
