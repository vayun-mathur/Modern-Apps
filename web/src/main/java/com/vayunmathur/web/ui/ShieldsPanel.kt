package com.vayunmathur.web.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalBottomSheet
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.web.R
import com.vayunmathur.web.Route
import com.vayunmathur.web.domain.EffectiveShields
import com.vayunmathur.web.domain.ShieldLevel
import com.vayunmathur.web.domain.ShieldsSettings
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.clearSiteShields
import com.vayunmathur.web.platform.updateShields
import com.vayunmathur.web.platform.updateSiteShields

/**
 * Brave's shields panel: the shield in the toolbar opens this for the current site.
 *
 * Changes are stored per host and take effect for new requests immediately, but the page
 * already rendered keeps whatever was injected into it, hence the reload affordance.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShieldsPanel(
    host: String,
    blockedCount: Int,
    viewModel: WebViewModel,
    onReload: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Read through the Room-backed flow, not the render-thread mirror, so the panel
    // recomposes as soon as a change lands.
    val overrides by viewModel.shieldSettings.collectAsStateWithLifecycle()
    val site = overrides.firstOrNull { it.host.equals(host, ignoreCase = true) }?.toSettings()
    val effective = EffectiveShields.resolve(viewModel.shields, site)

    fun update(transform: (ShieldsSettings) -> ShieldsSettings) {
        viewModel.updateSiteShields(host, transform(site ?: ShieldsSettings()))
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        ShieldsPanelSheetContent(
            host = host,
            blockedCount = blockedCount,
            effective = effective,
            onUpdate = ::update,
            onReset = { viewModel.updateSiteShields(host, ShieldsSettings()) },
            onReload = onReload,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun ShieldsPanelSheetContent(
    host: String,
    blockedCount: Int,
    effective: EffectiveShields,
    onUpdate: ((ShieldsSettings) -> ShieldsSettings) -> Unit,
    onReset: () -> Unit,
    onReload: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
            Text(
                stringResource(R.string.shields_for_host, host),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                if (effective.level == ShieldLevel.OFF) {
                    stringResource(R.string.shields_down)
                } else {
                    pluralStringResource(R.plurals.shields_blocked_count, blockedCount, blockedCount)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        Column(Modifier.fillMaxWidth().selectableGroup()) {
            ShieldLevel.entries.forEach { level ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(
                            selected = effective.level == level,
                            role = Role.RadioButton,
                            onClick = { onUpdate { it.copy(level = level) } },
                        )
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = effective.level == level,
                        onClick = null,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(level.titleRes), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            stringResource(level.descriptionRes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (effective.level != ShieldLevel.OFF) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            ShieldToggle(
                R.string.shields_block_trackers,
                R.string.shields_block_trackers_desc,
                effective.blockTrackers,
            ) { on -> onUpdate { it.copy(blockTrackers = on) } }
            ShieldToggle(
                R.string.shields_cosmetic,
                R.string.shields_cosmetic_desc,
                effective.cosmeticFiltering,
            ) { on -> onUpdate { it.copy(cosmeticFiltering = on) } }
            ShieldToggle(
                R.string.shields_fingerprint,
                R.string.shields_fingerprint_desc,
                effective.fingerprintProtection,
            ) { on -> onUpdate { it.copy(fingerprintProtection = on) } }
            ShieldToggle(
                R.string.shields_https,
                R.string.shields_https_desc,
                effective.httpsUpgrade,
            ) { on -> onUpdate { it.copy(httpsUpgrade = on) } }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onReset) {
                Text(stringResource(R.string.shields_reset_site), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { onReload(); onDismiss() }) {
                Text(stringResource(R.string.shields_reload_to_apply), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ShieldToggle(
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

private val ShieldLevel.titleRes: Int
    get() = when (this) {
        ShieldLevel.OFF -> R.string.off
        ShieldLevel.STANDARD -> R.string.shields_level_standard
        ShieldLevel.AGGRESSIVE -> R.string.shields_level_aggressive
    }

private val ShieldLevel.descriptionRes: Int
    get() = when (this) {
        ShieldLevel.OFF -> R.string.shields_level_off_desc
        ShieldLevel.STANDARD -> R.string.shields_level_standard_desc
        ShieldLevel.AGGRESSIVE -> R.string.shields_level_aggressive_desc
    }

/** Global shields host: collects overrides and renders [ShieldsContent]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShieldsPage(
    viewModel: WebViewModel,
    backStack: NavBackStack<Route>,
) {
    val overrides by viewModel.shieldSettings.collectAsStateWithLifecycle()
    ShieldsContent(
        global = viewModel.shields,
        overrides = overrides,
        onNavigateBack = { backStack.pop() },
        onUpdateGlobal = { viewModel.updateShields(it) },
        onResetOverride = { host -> viewModel.updateSiteShields(host, ShieldsSettings()) },
        onClearOverrides = { viewModel.clearSiteShields() },
    )
}
