package com.vayunmathur.launcher.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.ToggleChip
import androidx.wear.compose.material.ToggleChipDefaults
import com.vayunmathur.launcher.R
import com.vayunmathur.launcher.domain.WearAppViewMode
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem

/**
 * Our launcher-owned "App view" settings (stock keeps the same choice in
 * the system Settings app as a ListPreference titled "App view" with
 * "Grid view" / "List view" entries). Choosing a mode applies at once to
 * the drawer; the themed-icons toggle enables stock's monochrome themed
 * rendering in our icon pipeline (stock gates it behind a sysui flag that
 * defaults off, so our default is off too).
 */
@Composable
fun WearAppViewScreen(
    mode: WearAppViewMode,
    themedIcons: Boolean,
    onModeChange: (WearAppViewMode) -> Unit,
    onThemedIconsChange: (Boolean) -> Unit,
    onOpenOnPhone: () -> Unit = {},
) {
    val rows = listOf(WearAppViewMode.GRID, WearAppViewMode.LIST)
    val openOnPhoneLabel = stringResource(R.string.wear_open_on_phone)
    ScalingLazyColumn {
        item {
            Text(
                stringResource(R.string.wear_app_view),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .semantics { heading() },
            )
        }
        items(rows, key = { it.name }) { rowMode ->
            Chip(
                onClick = { onModeChange(rowMode) },
                label = {
                    Text(
                        stringResource(
                            if (rowMode == WearAppViewMode.GRID) {
                                R.string.wear_grid_view
                            } else {
                                R.string.wear_list_view
                            },
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                icon = { IconApps(tint = LocalContentColor.current) },
                colors = if (rowMode == mode) {
                    ChipDefaults.primaryChipColors()
                } else {
                    ChipDefaults.secondaryChipColors()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .semantics { selected = rowMode == mode },
            )
        }
        item {
            ToggleChip(
                checked = themedIcons,
                onCheckedChange = onThemedIconsChange,
                label = {
                    Text(
                        stringResource(R.string.wear_themed_icons),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                toggleControl = {
                    androidx.wear.compose.material.Icon(
                        imageVector = ToggleChipDefaults.checkboxIcon(checked = themedIcons),
                        contentDescription = null,
                    )
                },
                appIcon = { IconSettings(tint = LocalContentColor.current) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
        wearOpenOnPhoneItem(
            onClick = onOpenOnPhone,
            icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
            label = openOnPhoneLabel,
        )
    }
}
