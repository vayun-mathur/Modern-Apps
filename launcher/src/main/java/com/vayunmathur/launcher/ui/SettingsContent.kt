package com.vayunmathur.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.launcher.R
import com.vayunmathur.launcher.platform.LauncherViewModel
import com.vayunmathur.launcher.platform.SettingsActions
import com.vayunmathur.launcher.platform.SettingsUiState
import com.vayunmathur.library.ui.SettingsPage as LibrarySettingsPage

/**
 * Launcher settings, and the only route to the wallpaper chooser and the widget picker.
 *
 * Also what a long press on empty wallpaper opens, which is why Wallpaper and Widgets are the
 * first two rows rather than buried under the grid options.
 */
@Composable
fun SettingsContent(
    state: SettingsUiState,
    actions: SettingsActions,
    onBack: () -> Unit = {},
    onOpenWidgetPicker: () -> Unit = {},
) {
    LibrarySettingsPage(title = "Home settings", onNavigateBack = onBack) {
        Section {
            Action(
                title = "Wallpaper",
                onClick = actions::pickWallpaper,
            )
            Action(
                title = "Widgets",
                description = "Add to home screen",
                onClick = onOpenWidgetPicker,
            )
            if (!state.isDefaultHome) {
                Action(
                    title = "Set as default home app",
                    description = "For shortcuts, widgets, and wallpaper",
                    onClick = actions::requestDefaultHome,
                )
            }
        }

        Divider()

        Section(title = "Grid") {
            Choice(
                title = "Columns",
                selected = state.columns,
                options = LauncherViewModel.COLUMN_OPTIONS,
                label = { it.toString() },
                onSelect = actions::setColumns,
            )
            Choice(
                title = "Rows",
                selected = state.rows,
                options = LauncherViewModel.ROW_OPTIONS,
                label = { it.toString() },
                onSelect = actions::setRows,
            )
            Choice(
                title = "Favorites row",
                selected = state.hotseatSlots,
                options = LauncherViewModel.COLUMN_OPTIONS,
                label = { it.toString() },
                onSelect = actions::setHotseatSlots,
            )
        }

        Divider()

        Section(title = "Icons") {
            Toggle(
                title = "Show labels",
                description = "App names on home screen",
                checked = state.showLabels,
                onCheckedChange = actions::setShowLabels,
            )
            Slider(
                title = "Icon size",
                value = state.iconScale,
                onValueChange = actions::setIconScale,
                valueRange = LauncherViewModel.MIN_ICON_SCALE..LauncherViewModel.MAX_ICON_SCALE,
                valueLabel = "${(state.iconScale * 100).toInt()}%",
            )
            Toggle(
                title = "Add app icons to Home screen",
                description = "For new apps",
                checked = state.addAppsToHome,
                onCheckedChange = actions::setAddAppsToHome,
            )
            Toggle(
                title = "Notification dots",
                description = if (state.notificationListenerGranted) {
                    "Show dots for unread notifications"
                } else {
                    "Needs notification access"
                },
                checked = state.notificationDots,
                onCheckedChange = actions::setNotificationDots,
            )
            if (state.notificationDots && !state.notificationListenerGranted) {
                Action(
                    title = "Grant notification access",
                    description = "Open system settings",
                    onClick = actions::openNotificationListenerSettings,
                )
            }
            Toggle(
                title = "Themed icons",
                description = "Use monochrome icons when supported",
                checked = state.themedIcons,
                onCheckedChange = actions::setThemedIcons,
            )
        }

        Divider()

        Section(title = "Apps list settings") {
            Toggle(
                title = stringResource(R.string.settings_drawer_list_title),
                description = stringResource(R.string.settings_drawer_list_summary),
                checked = state.drawerListLayout,
                onCheckedChange = actions::setDrawerListLayout,
            )
            Toggle(
                title = "Show long app names",
                description = "Allow two-line names in app list",
                checked = state.drawerTwoLineLabels,
                onCheckedChange = actions::setDrawerTwoLineLabels,
            )
        }
    }
}
