package com.vayunmathur.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.platform.CalendarActions
import com.vayunmathur.calendar.platform.CalendarUiState
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** Permanent wide-screen sidebar showing view switcher and calendar visibility toggles. */
@Composable
internal fun CalendarWideSidebar(
    state: CalendarUiState,
    actions: CalendarActions,
    modifier: Modifier = Modifier,
) {
    val calendars =
        remember(state.calendars) {
            state.calendars.values.sortedBy { it.displayName.lowercase() }
        }
    LazyColumn(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.views_section),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
            )
        }
        items(CalendarViewModel.CalendarLayout.entries, key = { it.name }) { layout ->
            val selected = layout == state.layout
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        ).clickable(role = Role.RadioButton) { actions.setLayout(layout) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(layout.prettyNameRes),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color =
                        if (selected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (calendars.isNotEmpty()) {
            item {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.calendars_section),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
                )
            }
            items(calendars, key = { it.id }) { cal ->
                val visible = state.calendarVisibility[cal.id] ?: cal.visible
                val toggleDesc =
                    stringResource(
                        R.string.a11y_toggle_calendar_visibility_format,
                        cal.displayName,
                    )
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Checkbox) {
                                actions.setCalendarVisibility(cal.id, !visible)
                            }.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(Color(cal.color)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = cal.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Checkbox(
                        checked = visible,
                        onCheckedChange = { checked -> actions.setCalendarVisibility(cal.id, checked) },
                        modifier = Modifier.semantics { contentDescription = toggleDesc },
                    )
                }
            }
        }
    }
}
