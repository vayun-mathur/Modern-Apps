package com.vayunmathur.calendar.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.IconToday
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localizedMonthNames
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number

/**
 * Startup loading screen for `Route.Loading`: keeps the calendar top bar, month/year selector,
 * layout switcher, Today/Settings actions, and add FAB visible inside [AppScaffold] with
 * `isRefreshing = true` while leaving the calendar body clean until initial provider data lands.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarLoadingScreen(
    dateViewing: LocalDate,
    layout: CalendarViewModel.CalendarLayout = CalendarViewModel.CalendarLayout.FullWeek,
    onOpenDatePicker: (LocalDate) -> Unit = {},
    onSelectLayout: (CalendarViewModel.CalendarLayout) -> Unit = {},
    onJumpToday: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onCreateEvent: () -> Unit = {},
) {
    AppScaffold(
        isRefreshing = true,
        refreshEnabled = false,
        title = {
            val headerTitle =
                if (layout == CalendarViewModel.CalendarLayout.Year) {
                    dateViewing.year.toString()
                } else {
                    val mon = localizedMonthNames(DateNameStyle.SHORT)[dateViewing.month.number - 1]
                    stringResource(R.string.month_year_format, mon, dateViewing.year)
                }
            val goToDateDesc = stringResource(R.string.a11y_go_to_date_format, headerTitle)
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { onOpenDatePicker(dateViewing) }
                    .semantics(mergeDescendants = true) { contentDescription = goToDateDesc },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    headerTitle,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconArrowDropDown()
            }
        },
        actions = {
            var showLayoutMenu by remember { mutableStateOf(false) }
            val layoutDesc =
                stringResource(
                    R.string.a11y_calendar_view_format,
                    stringResource(layout.prettyNameRes),
                )
            Box {
                TextButton(
                    onClick = { showLayoutMenu = true },
                    modifier = Modifier.semantics { contentDescription = layoutDesc },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(layout.shortNameRes),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                        IconArrowDropDown(tint = MaterialTheme.colorScheme.primary)
                    }
                }
                DropdownMenu(expanded = showLayoutMenu, onDismissRequest = { showLayoutMenu = false }) {
                    CalendarViewModel.CalendarLayout.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(stringResource(option.prettyNameRes)) },
                            onClick = {
                                onSelectLayout(option)
                                showLayoutMenu = false
                            },
                        )
                    }
                }
            }

            IconButton(onClick = onJumpToday) {
                IconToday()
            }

            IconButton(onClick = onOpenSettings) {
                IconSettings()
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onCreateEvent) {
                IconAdd()
            }
        },
    ) { innerPadding ->
        Box(Modifier.padding(innerPadding).fillMaxSize())
    }
}
