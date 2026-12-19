package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.BuildConfig
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.library.ui.ColorScheme
import com.vayunmathur.library.ui.ExperimentalMaterial3ExpressiveApi
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.FloatingActionButtonMenu
import com.vayunmathur.library.ui.FloatingActionButtonMenuItem
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconLink
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.IconNavigationArrow
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.ToggleFloatingActionButton

/**
 * FAB over the map, just above the bottom panel. While the family list is
 * showing it is the plus (add) menu — add a person, create a saved place,
 * create a temporary link, and (dev builds only) bind a tracker — because
 * those routes have no other entry point on this page. While a person is
 * selected the history FAB replaces the plus FAB and opens that person's
 * history screen (`Route.PersonHistory`); the history screen itself hosts
 * no FAB, so there is no history action while already viewing history.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BoxScope.MainFabOverlay(
    state: MainPageUiState,
    actions: MainPageActions,
    peekHeight: Dp,
    sheetLiftPx: () -> Int,
    fabContainerColor: Color,
    fabContentColor: Color,
    lightScheme: ColorScheme,
    inPreview: Boolean,
) {
    if (state.watchSelected) return
    // FAB floats just above the sheet peek, lifting as the sheet expands.
    // Wrapped in the light scheme so it reads correctly over the light map.
    Box(
        Modifier.align(Alignment.BottomEnd)
            .padding(end = 16.dp, bottom = peekHeight + 16.dp)
            .offset { IntOffset(0, sheetLiftPx()) }
    ) {
        MaterialTheme(colorScheme = lightScheme) {
            if (state.selectedUserId != null) {
                val historyDesc = stringResource(R.string.fab_history_content_description)
                FloatingActionButton(
                    onClick = { actions.showHistory() },
                    modifier = Modifier.semantics { contentDescription = historyDesc },
                    containerColor = fabContainerColor,
                    contentColor = fabContentColor,
                ) {
                    IconHistory(tint = fabContentColor)
                }
            } else if (inPreview) {
                // The expressive FloatingActionButtonMenu is animation-driven and
                // does not render under Layoutlib; show the representative collapsed
                // "+" FAB (its default state) so the store image still reads right.
                val openMenuDesc = stringResource(R.string.fab_add_menu_open)
                FloatingActionButton(
                    onClick = { actions.addPerson() },
                    modifier = Modifier.semantics { contentDescription = openMenuDesc },
                    containerColor = fabContainerColor,
                    contentColor = fabContentColor,
                ) {
                    IconAdd(tint = fabContentColor)
                }
            } else {
                var expanded by rememberSaveable { mutableStateOf(false) }
                val toggleDesc = stringResource(
                    if (expanded) R.string.fab_add_menu_close else R.string.fab_add_menu_open,
                )
                FloatingActionButtonMenu(expanded, {
                    ToggleFloatingActionButton(
                        checked = expanded,
                        onCheckedChange = { expanded = it },
                        modifier = Modifier.semantics { contentDescription = toggleDesc },
                        containerColor = { progress -> lerp(fabContainerColor, fabContainerColor, progress) },
                    ) {
                        if (!expanded) IconAdd(tint = fabContentColor) else IconClose(tint = fabContentColor)
                    }
                }) {
                    FloatingActionButtonMenuItem({ expanded = false; actions.addPerson() },
                        { Text(stringResource(R.string.fab_person)) },
                        { IconPerson() })
                    FloatingActionButtonMenuItem({ expanded = false; actions.beginCreateWaypoint() },
                        { Text(stringResource(R.string.fab_location)) },
                        { IconLocationOn() })
                    FloatingActionButtonMenuItem({ expanded = false; actions.addLink() },
                        { Text(stringResource(R.string.fab_link)) },
                        { IconLink() })
                    if (BuildConfig.DEV_BUILD) {
                        FloatingActionButtonMenuItem({ expanded = false; actions.addTracker() },
                            { Text(stringResource(R.string.fab_tracker)) },
                            { IconNavigationArrow() })
                    }
                }
            }
        }
    }
}
