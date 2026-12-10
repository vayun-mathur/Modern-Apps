package com.vayunmathur.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.ListItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.data.Calendar

/**
 * Shared dropdown for picking an editable calendar, grouped by account. Used by the
 * ICS import screen and the in-app import dialog. The selection state is owned by the
 * caller; [onCreateNew], when provided, adds a "create new calendar" entry.
 */
@Composable
fun CalendarSelectorDropdown(
    calendars: List<Calendar>,
    selectedCalendar: Calendar?,
    modifier: Modifier = Modifier,
    onCreateNew: (() -> Unit)? = null,
    onSelect: (Calendar) -> Unit,
) {
    var showDropdown by remember { mutableStateOf(false) }
    val editable = calendars.filter(Calendar::canModify)
    val localLabel = stringResource(R.string.local_account)
    val grouped = editable.groupBy { it.accountName.ifEmpty { localLabel } }

    Box(modifier) {
        ListItem(
            content = {
                com.vayunmathur.library.ui.Text(
                    selectedCalendar?.displayName ?: stringResource(R.string.select_calendar),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingContent = {
                selectedCalendar?.color?.let { Box(Modifier.size(24.dp).background(Color(it), RectangleShape)) }
            },
            trailingContent = {
                IconArrowDropDown()
            },
            modifier = Modifier.clickable { showDropdown = true },
        )
        DropdownMenu(expanded = showDropdown, onDismissRequest = { showDropdown = false }) {
            grouped.forEach { (account, cals) ->
                DropdownMenuItem(
                    text = {
                        com.vayunmathur.library.ui.Text(
                            account,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = {},
                    enabled = false,
                )
                cals.forEach { cal ->
                    DropdownMenuItem(
                        text = {
                            com.vayunmathur.library.ui.Text(
                                cal.displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = { Box(Modifier.size(16.dp).background(Color(cal.color), RectangleShape)) },
                        onClick = {
                            onSelect(cal)
                            showDropdown = false
                        },
                    )
                }
            }
            if (onCreateNew != null) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { com.vayunmathur.library.ui.Text(stringResource(R.string.create_new_calendar)) },
                    onClick = {
                        showDropdown = false
                        onCreateNew()
                    },
                )
            }
        }
    }
}
