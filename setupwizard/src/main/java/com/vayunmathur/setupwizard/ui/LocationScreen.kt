package com.vayunmathur.setupwizard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SetupAction
import com.vayunmathur.library.ui.SetupScaffold
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.setupwizard.R
import com.vayunmathur.setupwizard.platform.SetupUiState

private const val DISABLED_CONTENT_ALPHA = 0.38f
private val MIN_TOUCH_TARGET = 48.dp

/**
 * Location services.
 *
 * Wi-Fi scanning is a device-wide setting, so a secondary user is not offered it - they would
 * be changing it for everyone. Network location and geocoding are not offered at all: Modern
 * Apps OS pins one on-device provider that serves both, so there is nothing to choose.
 */
@Composable
fun LocationScreen(
    state: SetupUiState,
    onLocationEnabled: (Boolean) -> Unit,
    onWifiScanningEnabled: (Boolean) -> Unit,
    onNext: () -> Unit,
) {
    val twoColumn = isExpandedWidth() && state.isPrimaryUser
    val locationTitle = stringResource(R.string.location_access_title)
    val locationSummary = stringResource(R.string.location_access_desc)
    val wifiTitle = stringResource(R.string.wifi_scanning_always_available_enabled_title)
    val wifiSummary = stringResource(R.string.wifi_scanning_always_available_enabled_desc)

    SetupScaffold(
        title = stringResource(R.string.location_services),
        icon = { IconLocationOn(modifier = Modifier.clearAndSetSemantics {}) },
        primaryAction = SetupAction(stringResource(R.string.next), onNext),
    ) {
        if (twoColumn) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                verticalAlignment = Alignment.Top,
            ) {
                SwitchCard(
                    title = locationTitle,
                    summary = locationSummary,
                    checked = state.locationEnabled,
                    onCheckedChange = onLocationEnabled,
                    modifier = Modifier.weight(1f),
                )
                SwitchCard(
                    title = wifiTitle,
                    summary = wifiSummary,
                    checked = state.wifiScanningEnabled,
                    // Scanning with Wi-Fi off only means anything while location is on, so the
                    // row follows it rather than sitting there doing nothing.
                    enabled = state.locationEnabled,
                    onCheckedChange = onWifiScanningEnabled,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            SwitchRow(
                title = locationTitle,
                summary = locationSummary,
                checked = state.locationEnabled,
                onCheckedChange = onLocationEnabled,
            )
            if (state.isPrimaryUser) {
                SwitchRow(
                    title = wifiTitle,
                    summary = wifiSummary,
                    checked = state.wifiScanningEnabled,
                    // Scanning with Wi-Fi off only means anything while location is on, so the
                    // row follows it rather than sitting there doing nothing.
                    enabled = state.locationEnabled,
                    onCheckedChange = onWifiScanningEnabled,
                )
            }
        }
    }
}

@Composable
private fun SwitchCard(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Card(
        modifier = modifier,
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        SwitchRow(
            title = title,
            summary = summary,
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val contentAlpha = if (enabled) 1f else DISABLED_CONTENT_ALPHA
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = MIN_TOUCH_TARGET)
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                ).then(modifier)
                .padding(vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
            )
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
