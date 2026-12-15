package com.vayunmathur.maps.ui
import com.vayunmathur.maps.data.string

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.verticalShape
import com.vayunmathur.library.util.firstLetterUppercase
import com.vayunmathur.library.util.localizedDayOfWeekNames
import com.vayunmathur.maps.R
import com.vayunmathur.maps.data.OpeningHours
import com.vayunmathur.maps.data.timeFormat
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

@Composable
internal fun OsmHours(
    openingHours: OpeningHours,
    todayOverride: Pair<DayOfWeek, String>? = null,
    now: LocalDateTime = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()),
    initialExpanded: Boolean = false,
) {
    var showDetails by rememberSaveable { mutableStateOf(initialExpanded) }

    val isOpen = openingHours.isOpen(now)
    val nextChangeTime = openingHours.nextStatusChangeTime(now)
    val openStr = stringResource(R.string.open)
    val closedStr = stringResource(R.string.closed_status)
    val closesAtStr = stringResource(R.string.closes_at, nextChangeTime.time.format(timeFormat))
    val opensAtStr = stringResource(R.string.opens_at, nextChangeTime.time.format(timeFormat))
    val openColor = MaterialTheme.colorScheme.tertiary
    val closedColor = MaterialTheme.colorScheme.error
    val liveLabel = stringResource(R.string.poi_hours_live)
    val nextDaySuffix = if (nextChangeTime.date != now.date) {
        localizedDayOfWeekNames(DateNameStyle.FULL)[nextChangeTime.date.dayOfWeek.isoDayNumber - 1]
    } else {
        null
    }
    Column {
        Card(shape = verticalShape(0, if (showDetails) 2 else 1)) {
            ListItem(
                {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (isOpen) openStr else closedStr,
                            color = if (isOpen) openColor else closedColor,
                        )
                        Text("\u2022")
                        Text(if (isOpen) closesAtStr else opensAtStr)
                        if (nextDaySuffix != null) {
                            Text(nextDaySuffix)
                        }
                    }
                },
                Modifier.clickable { showDetails = !showDetails },
                leadingContent = { IconSchedule() },
                colors = ListItemDefaults.colors(Color.Transparent),
            )
        }
        ExpandVisibility(visible = showDetails) {
            Spacer(Modifier.padding(2.dp))
            Card(shape = verticalShape(1, 2)) {
                for ((day, hours) in openingHours.openingHours()) {
                    // Today's row shows Google's live value when it sent one, tagged so
                    // the swap is visible; the other six stay straight off OSM.
                    val live = todayOverride?.takeIf { it.first == day }?.second
                    ListItem(
                        { Text(day.name.lowercase().firstLetterUppercase()) },
                        leadingContent = {},
                        trailingContent = {
                            if (live != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(live)
                                    Text(liveLabel, color = openColor)
                                }
                            } else {
                                Text(hours)
                            }
                        },
                        colors = ListItemDefaults.colors(Color.Transparent),
                    )
                }
            }
        }
    }
}
