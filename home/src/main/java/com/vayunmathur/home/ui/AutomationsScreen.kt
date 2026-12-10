package com.vayunmathur.home.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.AutomationRule
import com.vayunmathur.home.domain.AutomationRunResult
import com.vayunmathur.home.domain.AutomationTrigger
import com.vayunmathur.home.domain.HomeNetwork
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import java.text.DateFormat
import java.util.Date

/**
 * Phone automations: home Wi-Fi setup plus the arrive/leave rules.
 *
 * Detection is on this phone only: it watches this phone's own Wi-Fi and
 * runs the rules on this phone. Nothing is shared with anyone.
 */
@Composable
fun AutomationsScreen(
    enabled: Boolean,
    homeNetworks: List<HomeNetwork>,
    rules: List<AutomationRule>,
    results: List<AutomationRunResult>,
    currentNetworkLabel: String?,
    manualSsid: String,
    onManualSsidChange: (String) -> Unit,
    onNavigateBack: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onUseCurrentWifi: () -> Unit,
    onAddManualNetwork: () -> Unit,
    onRemoveNetwork: (HomeNetwork) -> Unit,
    onAddRule: () -> Unit,
    onEditRule: (String) -> Unit,
    onToggleRule: (AutomationRule, Boolean) -> Unit,
    onDeleteRule: (String) -> Unit,
) {
    val resultByRule = results.associateBy { it.ruleId }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val enableWithPermission: (Boolean) -> Unit = { on ->
        if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifLauncher.launch("android.permission.POST_NOTIFICATIONS")
        }
        onEnabledChange(on)
    }
    AppScaffold(
        title = stringResource(R.string.auto_title),
        onNavigateBack = onNavigateBack,
        actions = {
            IconButton(onClick = onAddRule) { IconAdd() }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "privacy") {
                Text(
                    stringResource(R.string.auto_privacy),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item(key = "enabled") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.auto_enabled)) },
                        supportingContent = { Text(stringResource(R.string.auto_enabled_body)) },
                        trailingContent = {
                            Switch(checked = enabled, onCheckedChange = enableWithPermission)
                        },
                    )
                }
            }
            item(key = "networks-title") {
                Text(stringResource(R.string.auto_networks_title), style = MaterialTheme.typography.titleMedium)
            }
            if (homeNetworks.isEmpty()) {
                item(key = "networks-empty") { Text(stringResource(R.string.auto_networks_empty)) }
            }
            items(homeNetworks, key = { it.ssid + "|" + (it.bssid ?: "") }) { network ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = {
                            Text(
                                network.ssid.ifBlank { stringResource(R.string.auto_network_bssid_only) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = network.bssid?.let { bssid -> { Text(bssid) } },
                        trailingContent = {
                            IconButton(onClick = { onRemoveNetwork(network) }) { IconDelete() }
                        },
                    )
                }
            }
            item(key = "network-add") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(
                            R.string.auto_current_network,
                            currentNetworkLabel ?: stringResource(R.string.auto_current_none),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = onUseCurrentWifi, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.auto_use_current))
                    }
                    Text(
                        stringResource(R.string.auto_identity_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LabeledTextField(
                        value = manualSsid,
                        onValueChange = onManualSsidChange,
                        label = stringResource(R.string.auto_manual_ssid),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = onAddManualNetwork, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.auto_add_network))
                    }
                }
            }
            item(key = "rules-title") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.auto_rules_title), style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = onAddRule) { Text(stringResource(R.string.auto_add_rule)) }
                }
            }
            if (rules.isEmpty()) {
                item(key = "rules-empty") { Text(stringResource(R.string.auto_rules_empty)) }
            }
            items(rules, key = { it.id }) { rule ->
                val result = resultByRule[rule.id]
                Card(onClick = { onEditRule(rule.id) }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text(rule.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Column {
                                Text(triggerLabel(rule.trigger))
                                if (result != null) {
                                    Text(resultLabel(result))
                                }
                            }
                        },
                        trailingContent = {
                            Row {
                                Switch(
                                    checked = rule.enabled,
                                    onCheckedChange = { onToggleRule(rule, it) },
                                )
                                IconButton(onClick = { onDeleteRule(rule.id) }) { IconDelete() }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun triggerLabel(trigger: AutomationTrigger): String =
    stringResource(
        if (trigger == AutomationTrigger.ARRIVE_HOME) R.string.auto_trigger_arrive else R.string.auto_trigger_leave,
    )

private fun resultLabel(result: AutomationRunResult): String {
    val whenText = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(result.firedAtMs))
    val state = if (result.ok) "OK" else "Failed"
    return "$state · $whenText · ${result.detail}"
}
