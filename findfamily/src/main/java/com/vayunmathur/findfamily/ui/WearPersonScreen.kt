package com.vayunmathur.findfamily.ui
import com.vayunmathur.findfamily.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.library.ui.IconMobileArrowRight
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.wearlink.wearDeleteItem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.WearFindFamilyStore
import com.vayunmathur.library.wearlink.findfamily.WearMotion
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import com.vayunmathur.library.wearlink.findfamily.wearRegionFor
import com.vayunmathur.findfamily.domain.wearAgeLabel
import com.vayunmathur.findfamily.domain.wearDistanceSummary
import com.vayunmathur.findfamily.domain.wearStaleLabel

/**
 * Per-person detail (Route carries [personId]): precise fix age,
 * accuracy, place label, battery/motion, and a relative view centred
 * on you (region centre) with this person highlighted. Stale fixes are
 * labelled with their age — precision is never faked.
 */
@Composable
fun WearPersonScreen(
    store: WearFindFamilyStore,
    personId: Long,
    onBack: () -> Unit,
) {
    val snapshot by store.snapshot.collectAsState()
    val person = snapshot.people.firstOrNull { it.id == personId }
    val self = snapshot.people.firstOrNull { it.isSelf }
    WearPersonContent(person = person, self = self, nowMillis = System.currentTimeMillis(), onBack = onBack)
}

/** Stateless person detail behind [WearPersonScreen]: person/self/instant are parameters for previews. */
@Composable
internal fun WearPersonContent(
    person: WearPerson?,
    self: WearPerson?,
    nowMillis: Long,
    onBack: () -> Unit,
) {
    val now = nowMillis
    val listState = rememberScalingLazyListState()
    val noLocationText = stringResource(R.string.wear_no_location)
    val lines: List<String> = if (person == null) {
        emptyList()
    } else {
        buildList {
            add(person.placeLabel.ifBlank { noLocationText })
            wearDistanceSummary(self, person).takeIf { it.isNotBlank() }?.let { add(it) }
            val age = wearAgeLabel(person.updatedAtMillis, now)
            if (age.isNotBlank()) add("Updated $age")
            wearStaleLabel(person, now).takeIf { it.isNotBlank() }?.let { add(it) }
            if (person.accuracyMeters >= 0) add("Accuracy ±${person.accuracyMeters} m")
            if (person.source == "NETWORK_SIGHTING") add("Seen nearby by another phone — approximate")
            if (person.source == "SHUTDOWN") add("Last fix before that phone switched off")
            if (person.source == "BATTERY_LOW") add("Last fix before that phone ran low")
            if (person.batteryPercent >= 0) add("Battery ${person.batteryPercent}%")
            add(
                when (person.motion) {
                    WearMotion.MOVING -> "Moving"
                    WearMotion.STATIONARY -> "Stationary"
                    WearMotion.UNKNOWN -> "Motion unknown"
                },
            )
            if (person.placeSinceMillis > 0L && person.placeLabel.isNotBlank()) {
                val since = wearAgeLabel(person.placeSinceMillis, now)
                if (since.isNotBlank()) add("At this place since $since")
            }
        }
    }

    val context = LocalContext.current

    val scope = rememberCoroutineScope()

    ScalingLazyColumn(state = listState) {
        item {
            Text(
                person?.name ?: "?",
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        if (person == null) {
            item {
                Text(
                    stringResource(R.string.wear_no_location),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            val region = wearRegionFor(listOfNotNull(self, person))
            if (region.hasCenter && person.latE7 != null) {
                item {
                    Box(Modifier.fillMaxWidth().height(150.dp).padding(horizontal = 8.dp)) {
                        WearRelativeCanvas(
                            region = region,
                            people = listOfNotNull(self, person),
                            nowMillis = now,
                            highlightId = person.id,
                        )
                    }
                }
            }
            items(lines.size) { index ->
                Text(
                    lines[index],
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                )
            }
        }
        wearOpenOnPhoneItem(onClick = { scope.launch { WearLinkBridge.get(context).sendMessage("/findfamily/open-on-phone", ByteArray(0)) } }, icon = { IconMobileArrowRight(tint = androidx.compose.ui.graphics.Color.White) })
    }
}
