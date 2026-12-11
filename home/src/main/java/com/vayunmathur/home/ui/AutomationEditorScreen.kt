package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.AutomationActionKind
import com.vayunmathur.home.domain.AutomationRule
import com.vayunmathur.home.domain.AutomationTrigger
import com.vayunmathur.home.domain.LevelScale
import com.vayunmathur.home.domain.endpointForCluster
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text

/**
 * Create/edit one arrive/leave automation rule. Route-based editor: opening
 * it is a navigation, never an in-screen dialog state machine.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationEditorScreen(
    existing: AutomationRule?,
    snapshot: HubSnapshotDto?,
    onNavigateBack: () -> Unit,
    onSave: (AutomationRule) -> Unit,
) {
    var name by rememberSaveable(existing?.id) { mutableStateOf(existing?.name ?: "") }
    var trigger by rememberSaveable(existing?.id) { mutableStateOf(existing?.trigger ?: AutomationTrigger.ARRIVE_HOME) }
    var actionKind by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.actionKind ?: AutomationActionKind.NOTIFICATION)
    }
    var text by rememberSaveable(existing?.id) { mutableStateOf(existing?.text ?: "") }
    var deviceNodeId by rememberSaveable(existing?.id) { mutableStateOf(existing?.deviceNodeId) }
    var useLevel by rememberSaveable(existing?.id) { mutableStateOf(existing?.useLevel ?: false) }
    var turnOn by rememberSaveable(existing?.id) { mutableStateOf(existing?.turnOn ?: true) }
    var level by rememberSaveable(existing?.id) { mutableIntStateOf(existing?.level ?: LevelScale.MATTER_MAX) }

    val devices = snapshot?.devices.orEmpty()
    val selectedDevice = devices.firstOrNull { it.nodeId == deviceNodeId }
    val canSave = name.isNotBlank() && (actionKind != AutomationActionKind.MATTER_DEVICE || deviceNodeId != null)

    AppScaffold(
        title =
            stringResource(
                if (existing == null) R.string.auto_editor_new else R.string.auto_editor_edit,
            ),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LabeledTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.auto_rule_name),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.auto_editor_trigger),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChoiceButton(
                        label = stringResource(R.string.auto_trigger_arrive),
                        selected = trigger == AutomationTrigger.ARRIVE_HOME,
                        onClick = { trigger = AutomationTrigger.ARRIVE_HOME },
                    )
                    ChoiceButton(
                        label = stringResource(R.string.auto_trigger_leave),
                        selected = trigger == AutomationTrigger.LEAVE_HOME,
                        onClick = { trigger = AutomationTrigger.LEAVE_HOME },
                    )
                }
                Text(
                    stringResource(R.string.auto_editor_action),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChoiceButton(
                        label = stringResource(R.string.auto_action_notify),
                        selected = actionKind == AutomationActionKind.NOTIFICATION,
                        onClick = { actionKind = AutomationActionKind.NOTIFICATION },
                    )
                    ChoiceButton(
                        label = stringResource(R.string.auto_action_todo),
                        selected = actionKind == AutomationActionKind.TODO_TASK,
                        onClick = { actionKind = AutomationActionKind.TODO_TASK },
                    )
                    ChoiceButton(
                        label = stringResource(R.string.auto_action_device),
                        selected = actionKind == AutomationActionKind.MATTER_DEVICE,
                        onClick = { actionKind = AutomationActionKind.MATTER_DEVICE },
                    )
                }
                when (actionKind) {
                    AutomationActionKind.NOTIFICATION, AutomationActionKind.TODO_TASK -> {
                        LabeledTextField(
                            value = text,
                            onValueChange = { text = it },
                            label = stringResource(R.string.auto_action_text),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    AutomationActionKind.MATTER_DEVICE -> {
                        if (devices.isEmpty()) {
                            Text(stringResource(R.string.auto_no_devices))
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            devices.forEach { device ->
                                ChoiceButton(
                                    label = device.name,
                                    selected = deviceNodeId == device.nodeId,
                                    onClick = { deviceNodeId = device.nodeId },
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ChoiceButton(
                                label = stringResource(R.string.device_on),
                                selected = !useLevel && turnOn,
                                onClick = {
                                    useLevel = false
                                    turnOn = true
                                },
                            )
                            ChoiceButton(
                                label = stringResource(R.string.device_off),
                                selected = !useLevel && !turnOn,
                                onClick = {
                                    useLevel = false
                                    turnOn = false
                                },
                            )
                            ChoiceButton(
                                label = stringResource(R.string.auto_action_level),
                                selected = useLevel,
                                onClick = { useLevel = true },
                            )
                        }
                        if (useLevel) {
                            val levelLabel = stringResource(R.string.device_level)
                            val levelValueText = stringResource(R.string.device_level_value, level)
                            Text(levelValueText)
                            Slider(
                                value = level.toFloat(),
                                onValueChange = { level = LevelScale.fromSlider(it) },
                                valueRange = 0f..LevelScale.MATTER_MAX.toFloat(),
                                modifier =
                                    Modifier.fillMaxWidth().semantics {
                                        contentDescription = levelLabel
                                        stateDescription = levelValueText
                                    },
                            )
                        }
                        Text(
                            stringResource(R.string.auto_device_honest),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Button(
                    onClick = {
                        if (!canSave) return@Button
                        val device = selectedDevice
                        val targetCluster = if (useLevel) ClusterId.LEVEL_CONTROL else ClusterId.ON_OFF
                        onSave(
                            AutomationRule(
                                id = existing?.id ?: newRuleId(name),
                                name = name.trim(),
                                trigger = trigger,
                                actionKind = actionKind,
                                enabled = existing?.enabled ?: true,
                                deviceNodeId = deviceNodeId,
                                deviceEndpoint =
                                    device?.let {
                                        endpointForCluster(it.endpoints, targetCluster)
                                    } ?: (existing?.deviceEndpoint ?: 1),
                                deviceName = device?.name ?: (existing?.deviceName ?: ""),
                                useLevel = useLevel,
                                turnOn = turnOn,
                                level = level,
                                text = text.trim(),
                                cooldownMs = existing?.cooldownMs ?: AutomationRule.DEFAULT_COOLDOWN_MS,
                            ),
                        )
                    },
                    enabled = canSave,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.auto_save)) }
            }
        }
    }
}

@Composable
private fun ChoiceButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val modifier = Modifier.semantics { this.selected = selected }
    if (selected) {
        Button(onClick = onClick, modifier = modifier) { Text(label) }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier) { Text(label) }
    }
}

/** Stable-enough local id for a rule created on this phone. */
private fun newRuleId(name: String): String {
    val slug =
        name
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifBlank { "rule" }
    return "$slug-${System.nanoTime()}"
}
