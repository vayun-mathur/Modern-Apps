package com.vayunmathur.updater.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.appBarScrollBehavior
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.updater.R
import com.vayunmathur.updater.platform.UpdaterUiState

private val WideLayoutMaxWidth = 1040.dp

/** Current build, whether an update is waiting, and the two settings. */
@Composable
fun UpdaterScreen(
    state: UpdaterUiState,
    onCheckNow: () -> Unit,
    onAutoInstallChanged: (Boolean) -> Unit,
    onMeteredAllowedChanged: (Boolean) -> Unit,
) {
    val scrollBehavior = appBarScrollBehavior()
    val useTwoPane = isExpandedWidth() || (isMediumWidth() && isCompactHeight())
    AppScaffold(
        title = stringResource(R.string.app_name),
        scrollBehavior = scrollBehavior,
        isRefreshing = state.checking,
        onRefresh = onCheckNow,
    ) { padding ->
        if (useTwoPane) {
            // Side-by-side panes on tablets, foldables, desktop, and landscape phones so the
            // status card and automatic-update controls both stay visible without excess scrolling.
            DesktopMaxWidthContainer(
                modifier = Modifier.padding(padding),
                maxWidth = WideLayoutMaxWidth,
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    UpdateStatusCard(
                        state = state,
                        onCheckNow = onCheckNow,
                        modifier = Modifier.weight(1f),
                    )
                    UpdatePreferencesSection(
                        state = state,
                        onAutoInstallChanged = onAutoInstallChanged,
                        onMeteredAllowedChanged = onMeteredAllowedChanged,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            // Single column on compact/portrait windows, letterboxed at 720dp on medium widths.
            DesktopMaxWidthContainer(Modifier.padding(padding)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 16.dp),
                ) {
                    UpdateStatusCard(
                        state = state,
                        onCheckNow = onCheckNow,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    UpdatePreferencesSection(
                        state = state,
                        onAutoInstallChanged = onAutoInstallChanged,
                        onMeteredAllowedChanged = onMeteredAllowedChanged,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateStatusCard(
    state: UpdaterUiState,
    onCheckNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = statusHeadline(state),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier.semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    },
            )
            Spacer(Modifier.height(4.dp))
            val buildText =
                if (state.currentBuild.isEmpty()) {
                    stringResource(R.string.build_unknown)
                } else {
                    stringResource(R.string.current_build, state.currentBuild)
                }
            Text(
                text = buildText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            state.lastFailure?.let { reason ->
                Spacer(Modifier.height(8.dp))
                // Shown verbatim: "could not reach <url>" and "server did not return a
                // metadata line" are different problems, and the second one is ours.
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (!state.checking) {
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onCheckNow,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.check_now),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdatePreferencesSection(
    state: UpdaterUiState,
    onAutoInstallChanged: (Boolean) -> Unit,
    onMeteredAllowedChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSection(
        title = stringResource(R.string.update_preferences),
        modifier = modifier,
    ) {
        SettingsSwitchRow(
            title = stringResource(R.string.auto_install),
            supportingText = stringResource(R.string.auto_install_desc),
            checked = state.autoInstall,
            onCheckedChange = onAutoInstallChanged,
        )
        SettingsSwitchRow(
            title = stringResource(R.string.metered_allowed),
            supportingText = stringResource(R.string.metered_allowed_desc),
            checked = state.meteredAllowed,
            onCheckedChange = onMeteredAllowedChanged,
            enabled = state.autoInstall,
        )
    }
}

@Composable
private fun statusHeadline(state: UpdaterUiState): String =
    when {
        state.checking -> stringResource(R.string.checking)
        state.available != null -> stringResource(R.string.update_available, state.available.build)
        state.lastFailure != null -> stringResource(R.string.check_failed)
        state.lastCheckedMillis > 0L -> stringResource(R.string.up_to_date)
        else -> stringResource(R.string.not_checked_yet)
    }
