package com.vayunmathur.backup.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.backup.R
import com.vayunmathur.backup.platform.BackupUiState
import com.vayunmathur.backup.ui.components.BackendSection
import com.vayunmathur.backup.ui.components.destinationLabel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberIs24Hour
import kotlin.time.Instant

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
    val transparentListItemColors = ListItemDefaults.colors(containerColor = Color.Transparent)

    AppScaffold(title = stringResource(R.string.app_name), isRefreshing = state.busy) { padding ->
        // Letterboxed on expanded windows so the form keeps a readable measure.
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                if (state.busy && state.message == null) {
                    Text(stringResource(R.string.dashboard_working))
                }

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(stringResource(R.string.dashboard_status), style = MaterialTheme.typography.titleMedium)
                        Text(
                            state.settings.destinationLabel(LocalContext.current),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (state.settings.lastRun > 0) {
                                val lastRun = Instant.fromEpochMilliseconds(state.settings.lastRun)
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

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 8.dp).fillMaxWidth()) {
                        Text(
                            stringResource(R.string.dashboard_what_to_back_up),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        ListItem(
                            modifier = Modifier.toggleable(
                                value = state.settings.appBackupEnabled,
                                enabled = !state.busy,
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
                                    checked = state.settings.appBackupEnabled,
                                    onCheckedChange = null,
                                    enabled = !state.busy,
                                )
                            },
                        )
                        ListItem(
                            modifier = Modifier.toggleable(
                                value = state.settings.fileBackupEnabled,
                                enabled = !state.busy,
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
                                    checked = state.settings.fileBackupEnabled,
                                    onCheckedChange = null,
                                    enabled = !state.busy,
                                )
                            },
                        )
                    }
                }

                Button(
                    onClick = onBackupNow,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.dashboard_backup_now)) }

                OutlinedButton(
                    onClick = onRestoreNow,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.dashboard_restore_files)) }

                BackendSection(
                    settings = state.settings,
                    onPickFolder = onPickFolder,
                    onSetWebDav = onSetWebDav,
                    enabled = !state.busy,
                )
            }
        }
    }
}
