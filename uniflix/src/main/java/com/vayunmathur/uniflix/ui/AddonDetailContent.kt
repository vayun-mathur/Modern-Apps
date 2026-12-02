package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.platform.AddonRow

/**
 * Stateless per-addon detail body: manifest identity, health, toggles and
 * settings JSON for one [AddonRow]. Split out of [AddonDetailScreen] so
 * screenshot captures render it from a literal row.
 */
@Composable
fun AddonDetailContent(
    row: AddonRow?,
    onBack: () -> Unit,
    onToggleEnabled: (AddonRow) -> Unit = {},
    onToggleDefault: (AddonRow) -> Unit = {},
    onTest: (AddonRow) -> Unit = {},
    onRefresh: (AddonRow) -> Unit = {},
    onSaveConfig: (Long, String) -> Unit = { _, _ -> },
    onRemove: (AddonRow) -> Unit = {},
) {
    AppScaffold(
        title = row?.entity?.name ?: "Addon",
        onNavigateBack = onBack,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            if (row == null) {
                Text("Addon not found.", modifier = Modifier.padding(16.dp))
                return@DesktopMaxWidthContainer
            }
            val entity = row.entity
            var configDraft by remember(entity.configJson) { mutableStateOf(entity.configJson) }
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Manifest: ${entity.manifestUrl}", style = MaterialTheme.typography.bodySmall)
                if (entity.version.isNotBlank()) {
                    Text("Version: ${entity.version}")
                }
                entity.lastError?.let { Text("Last error: $it") }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Enabled")
                    Switch(checked = entity.enabled, onCheckedChange = { onToggleEnabled(row) })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Default addon")
                    Switch(
                        checked = row.isDefault,
                        onCheckedChange = { onToggleDefault(row) },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onTest(row) }) { Text("Test") }
                    OutlinedButton(onClick = { onRefresh(row) }) { Text("Refresh manifest") }
                }
                Text("Addon settings (JSON)", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = configDraft,
                    onValueChange = { configDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
                Button(
                    onClick = { onSaveConfig(entity.dbId, configDraft) },
                    enabled = configDraft != entity.configJson,
                ) { Text("Save settings") }
                OutlinedButton(onClick = { onRemove(row) }) { Text("Remove addon") }
            }
        }
    }
}
