package com.vayunmathur.watch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExposedDropdownMenu
import com.vayunmathur.library.ui.ExposedDropdownMenuAnchorType
import com.vayunmathur.library.ui.ExposedDropdownMenuBox
import com.vayunmathur.library.ui.ExposedDropdownMenuDefaults
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.watch.R
import com.vayunmathur.watch.platform.bootstrap.BootstrapProgress
import com.vayunmathur.watch.platform.bootstrap.BootstrapStep
import com.vayunmathur.watch.platform.bootstrap.DiscoveredAdbService

/** Stateless single-step Wi-Fi watch setup screen: scan, dropdown picker, pairing code, progress. */
@Composable
fun BootstrapContent(
    progress: BootstrapProgress?,
    pairingServices: List<DiscoveredAdbService>,
    selectedPairing: DiscoveredAdbService?,
    onScanPairing: () -> Unit,
    onSelectPairing: (DiscoveredAdbService) -> Unit,
    pairingCode: String,
    canPairAndInstall: Boolean,
    onPairingCodeChange: (String) -> Unit,
    onPairAndInstall: () -> Unit,
) {
    AppScaffold(title = stringResource(R.string.bootstrap_title)) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                Text(
                    text = stringResource(R.string.bootstrap_heading),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    BOOTSTRAP_INSTRUCTIONS.forEach { stepRes ->
                        Text(
                            text = stringResource(stepRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(Spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        FilledTonalButton(onClick = onScanPairing, modifier = Modifier.fillMaxWidth()) {
                            Text(text = stringResource(R.string.bootstrap_scan_pairing_button))
                        }
                        WatchServiceDropdown(
                            services = pairingServices,
                            selected = selectedPairing,
                            placeholder = stringResource(R.string.bootstrap_select_pairing_watch),
                            emptyHint = stringResource(R.string.bootstrap_pairing_empty),
                            onSelect = onSelectPairing,
                        )
                        OutlinedTextField(
                            value = pairingCode,
                            onValueChange = onPairingCodeChange,
                            label = { Text(text = stringResource(R.string.bootstrap_code_label)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = onPairAndInstall, enabled = canPairAndInstall) {
                            Text(text = stringResource(R.string.bootstrap_pair))
                        }
                    }
                }
                progress?.let { current -> BootstrapProgressCard(current) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchServiceDropdown(
    services: List<DiscoveredAdbService>,
    selected: DiscoveredAdbService?,
    placeholder: String,
    emptyHint: String,
    onSelect: (DiscoveredAdbService) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val enabled = services.isNotEmpty()
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = selected?.label.orEmpty(),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(text = placeholder) },
            supportingText = if (!enabled) ({ Text(text = emptyHint) }) else null,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            services.forEach { service ->
                DropdownMenuItem(
                    text = { Text(text = service.label) },
                    onClick = {
                        expanded = false
                        onSelect(service)
                    },
                )
            }
        }
    }
}

@Composable
private fun BootstrapProgressCard(current: BootstrapProgress) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                text = stringResource(stepStringRes(current.step)),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleSmall,
            )
            if (current.detail.isNotEmpty()) {
                Text(
                    text = current.detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (current.fraction > 0f && current.step != BootstrapStep.FAILED) {
                LinearProgressIndicator(
                    progress = { current.fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private val BOOTSTRAP_INSTRUCTIONS =
    listOf(
        R.string.bootstrap_instruction_1,
        R.string.bootstrap_instruction_2,
        R.string.bootstrap_instruction_3,
        R.string.bootstrap_instruction_4,
    )

private fun stepStringRes(step: BootstrapStep): Int =
    when (step) {
        BootstrapStep.PAIRING -> R.string.bootstrap_step_pairing
        BootstrapStep.PAIRED -> R.string.bootstrap_step_paired
        BootstrapStep.CONNECTING -> R.string.bootstrap_step_connecting
        BootstrapStep.FETCHING_INDEX -> R.string.bootstrap_step_index
        BootstrapStep.DOWNLOADING -> R.string.bootstrap_step_downloading
        BootstrapStep.VERIFYING -> R.string.bootstrap_step_verifying
        BootstrapStep.INSTALLING -> R.string.bootstrap_step_installing
        BootstrapStep.STARTING -> R.string.bootstrap_step_starting
        BootstrapStep.DONE -> R.string.bootstrap_step_done
        BootstrapStep.FAILED -> R.string.bootstrap_step_failed
    }
