package com.vayunmathur.web.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.web.R
import com.vayunmathur.web.data.ShieldSetting
import com.vayunmathur.web.domain.EffectiveShields
import com.vayunmathur.web.domain.ShieldLevel
import com.vayunmathur.web.domain.ShieldsSettings

/**
 * Stateless shields settings body: global defaults plus site exceptions.
 * Split out of the shields page so screenshot captures render it from
 * literal settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShieldsContent(
    global: ShieldsSettings,
    overrides: List<ShieldSetting>,
    onNavigateBack: () -> Unit,
    onUpdateGlobal: (ShieldsSettings) -> Unit = {},
    onResetOverride: (String) -> Unit = {},
    onClearOverrides: () -> Unit = {},
) {
    AppScaffold(
        title = stringResource(R.string.shields),
        navigationIcon = { IconNavigation(onNavigateBack) },
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Text(
                    stringResource(R.string.shields_level),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .semantics { heading() },
                )
            }
            item {
                Column(Modifier.fillMaxWidth().selectableGroup()) {
                    ShieldLevel.entries.forEach { level ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = global.level == level,
                                    role = Role.RadioButton,
                                    onClick = { onUpdateGlobal(global.copy(level = level)) },
                                )
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = global.level == level,
                                onClick = null,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(shieldLevelTitleRes(level)), style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    stringResource(shieldLevelDescriptionRes(level)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item {
                ShieldToggleRow(
                    R.string.shields_block_trackers,
                    R.string.shields_block_trackers_desc,
                    global.blockTrackers != false,
                ) { on -> onUpdateGlobal(global.copy(blockTrackers = on)) }
            }
            item {
                ShieldToggleRow(
                    R.string.shields_cosmetic,
                    R.string.shields_cosmetic_desc,
                    global.cosmeticFiltering != false,
                ) { on -> onUpdateGlobal(global.copy(cosmeticFiltering = on)) }
            }
            item {
                ShieldToggleRow(
                    R.string.shields_fingerprint,
                    R.string.shields_fingerprint_desc,
                    global.fingerprintProtection != false,
                ) { on -> onUpdateGlobal(global.copy(fingerprintProtection = on)) }
            }
            item {
                ShieldToggleRow(
                    R.string.shields_https,
                    R.string.shields_https_desc,
                    global.httpsUpgrade != false,
                ) { on -> onUpdateGlobal(global.copy(httpsUpgrade = on)) }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item {
                Text(
                    stringResource(R.string.shields_site_exceptions),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .semantics { heading() },
                )
            }
            if (overrides.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.shields_no_site_exceptions),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            } else {
                items(overrides, key = { it.host }) { override ->
                    ListItem(
                        headlineContent = { Text(override.host, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Text(stringResource(shieldLevelTitleRes(EffectiveShields.resolve(global, override.toSettings()).level)))
                        },
                        modifier = Modifier.clickable { onResetOverride(override.host) },
                    )
                }
                item {
                    TextButton(
                        onClick = onClearOverrides,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    ) { Text(stringResource(R.string.shields_clear_exceptions)) }
                }
            }
        }
        }
    }
}

@Composable
private fun ShieldToggleRow(
    titleRes: Int,
    descriptionRes: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SettingsSwitchRow(
        title = stringResource(titleRes),
        supportingText = stringResource(descriptionRes),
        checked = checked,
        onCheckedChange = onCheckedChange,
    )
}

private fun shieldLevelTitleRes(level: ShieldLevel): Int = when (level) {
    ShieldLevel.OFF -> UiR.string.off
    ShieldLevel.STANDARD -> R.string.shields_level_standard
    ShieldLevel.AGGRESSIVE -> R.string.shields_level_aggressive
}

private fun shieldLevelDescriptionRes(level: ShieldLevel): Int = when (level) {
    ShieldLevel.OFF -> R.string.shields_level_off_desc
    ShieldLevel.STANDARD -> R.string.shields_level_standard_desc
    ShieldLevel.AGGRESSIVE -> R.string.shields_level_aggressive_desc
}
