package com.vayunmathur.backup.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.backup.R
import com.vayunmathur.backup.data.BackupSettings
import com.vayunmathur.backup.platform.BackupUiState
import com.vayunmathur.backup.ui.components.BackendSection
import com.vayunmathur.backup.ui.components.destinationLabel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberIs24Hour
import kotlin.time.Instant

private val EXPANDED_DASHBOARD_MAX_WIDTH = 1120.dp

/** Main screen once set up: status, per-category toggles, run-now, and restore. */
@Composable
fun DashboardScreen(
    state: BackupUiState,
    onPickFolder: () -> Unit,
    onSetWebDav: (String, String, String) -> Unit,
    onAppBackupToggle: (Boolean) -> Unit,
    onFileBackupToggle: (Boolean) -> Unit,
    onBackupNow: () -> Unit,
    onRestoreNow: () -> Unit,
) {
    val is24Hour = rememberIs24Hour()
    val isExpanded = isExpandedWidth()
    val currentPickFolder by rememberUpdatedState(onPickFolder)
    val currentSetWebDav by rememberUpdatedState(onSetWebDav)

    // Movable destination pane preserves in-progress WebDAV edits across live fold/unfold
    // switches between the single-column and two-column dashboard layouts.
    val backendPane = remember {
        movableContentOf { settings: BackupSettings, enabled: Boolean ->
            BackendSection(
                settings = settings,
                onPickFolder = { currentPickFolder() },
                onSetWebDav = { u, user, p -> currentSetWebDav(u, user, p) },
                enabled = enabled,
            )
        }
    }

    AppScaffold(title = stringResource(R.string.app_name), isRefreshing = state.busy) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = if (isExpanded) EXPANDED_DASHBOARD_MAX_WIDTH else DesktopContentMaxWidth,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                DashboardBanners(state)

                if (isExpanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            DashboardStatusCard(state.settings, is24Hour)
                            DashboardCategoriesCard(
                                settings = state.settings,
                                enabled = !state.busy,
                                onAppBackupToggle = onAppBackupToggle,
                                onFileBackupToggle = onFileBackupToggle,
                            )
                            DashboardActions(
                                enabled = !state.busy,
                                onBackupNow = onBackupNow,
                                onRestoreNow = onRestoreNow,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            backendPane(state.settings, !state.busy)
                        }
                    }
                } else {
                    DashboardStatusCard(state.settings, is24Hour)
                    DashboardCategoriesCard(
                        settings = state.settings,
                        enabled = !state.busy,
                        onAppBackupToggle = onAppBackupToggle,
                        onFileBackupToggle = onFileBackupToggle,
                    )
                    DashboardActions(
                        enabled = !state.busy,
                        onBackupNow = onBackupNow,
                        onRestoreNow = onRestoreNow,
                    )
                    backendPane(state.settings, !state.busy)
                }
            }
        }
    }
}

@Composable
private fun DashboardBanners(state: BackupUiState) {
    state.error?.let {
        Text(
            it,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        )
    }
    state.message?.let {
        Text(
            it,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    if (state.busy && state.message == null) {
        Text(
            stringResource(R.string.dashboard_working),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun DashboardStatusCard(
    settings: BackupSettings,
    is24Hour: Boolean,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(R.string.dashboard_status),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                settings.destinationLabel(LocalContext.current),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (settings.lastRun > 0) {
                    val lastRun = Instant.fromEpochMilliseconds(settings.lastRun)
                    stringResource(
                        R.string.dashboard_last_run,
                        DateString.dateTime(lastRun, is24Hour),
                    )
                } else {
                    stringResource(R.string.dashboard_no_backup_yet)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun DashboardCategoriesCard(
    settings: BackupSettings,
    enabled: Boolean,
    onAppBackupToggle: (Boolean) -> Unit,
    onFileBackupToggle: (Boolean) -> Unit,
) {
    val transparentListItemColors = ListItemDefaults.colors(containerColor = Color.Transparent)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp).fillMaxWidth()) {
            Text(
                stringResource(R.string.dashboard_what_to_back_up),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { heading() },
            )
            ListItem(
                modifier = Modifier.toggleable(
                    value = settings.appBackupEnabled,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onAppBackupToggle,
                ),
                colors = transparentListItemColors,
                headlineContent = {
                    Text(
                        stringResource(R.string.dashboard_app_data),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                supportingContent = {
                    Text(
                        stringResource(R.string.dashboard_app_data_hint),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = settings.appBackupEnabled,
                        onCheckedChange = null,
                        enabled = enabled,
                    )
                },
            )
            ListItem(
                modifier = Modifier.toggleable(
                    value = settings.fileBackupEnabled,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onFileBackupToggle,
                ),
                colors = transparentListItemColors,
                headlineContent = {
                    Text(
                        stringResource(R.string.dashboard_media),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                supportingContent = {
                    Text(
                        stringResource(R.string.dashboard_media_hint),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = settings.fileBackupEnabled,
                        onCheckedChange = null,
                        enabled = enabled,
                    )
                },
            )
        }
    }
}

@Composable
private fun DashboardActions(
    enabled: Boolean,
    onBackupNow: () -> Unit,
    onRestoreNow: () -> Unit,
) {
    Button(
        onClick = onBackupNow,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.dashboard_backup_now)) }

    OutlinedButton(
        onClick = onRestoreNow,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.dashboard_restore_files)) }
}
