package com.vayunmathur.parentalcontrols.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.platform.SupervisableApp
import com.vayunmathur.parentalcontrols.platform.SupervisionUiState
import com.vayunmathur.library.ui.R as UiR

/** Actions the app-limits screen can take. */
data class AppLimitsActions(
    val onLimitChange: (String, Int?) -> Unit,
)

/** A daily cap per app, in whole minutes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppLimitsScreen(
    state: SupervisionUiState,
    actions: AppLimitsActions,
) {
    var editingPackage by rememberSaveable { mutableStateOf<String?>(null) }

    AppScaffold(
        title = stringResource(R.string.limits_title),
    ) { pad ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(pad)) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                if (state.apps.isEmpty()) {
                    item {
                        SettingsRow(
                            title =
                                stringResource(
                                    if (state.loading) R.string.apps_loading else R.string.apps_empty,
                                ),
                        )
                    }
                }

                items(state.apps.size, key = { state.apps[it].packageName }) { index ->
                    val app = state.apps[index]
                    val minutes = app.rule?.dailyLimitMinutes
                    SettingsRow(
                        title = app.label,
                        supportingText =
                            minutes?.let { formatLimit(it) }
                                ?: stringResource(R.string.limits_none),
                        onClick = { editingPackage = app.packageName },
                    )
                }
            }
        }
    }

    val target = editingPackage?.let { pkg -> state.apps.firstOrNull { it.packageName == pkg } }
    if (target != null) {
        key(target.packageName) {
            LimitPickerDialog(
                app = target,
                onDismiss = { editingPackage = null },
                onPick = { minutes ->
                    actions.onLimitChange(target.packageName, minutes)
                    editingPackage = null
                },
            )
        }
    }
}

/**
 * A fixed set of durations rather than free entry.
 *
 * The platform rejects anything over 24 h and anything negative, and a text field invites both.
 * These are the values a parent actually picks.
 */
@Composable
private fun LimitPickerDialog(
    app: SupervisableApp,
    onDismiss: () -> Unit,
    onPick: (Int?) -> Unit,
) {
    val current = app.rule?.dailyLimitMinutes
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            SettingsSection(modifier = Modifier.verticalScroll(rememberScrollState())) {
                SettingsRow(
                    title = stringResource(R.string.limits_none),
                    trailingContent = if (current == null) ({ IconCheck() }) else null,
                    onClick = { onPick(null) },
                    modifier =
                        Modifier.semantics {
                            selected = current == null
                            role = Role.RadioButton
                        },
                )
                for (minutes in CHOICES) {
                    val isSelected = current == minutes
                    SettingsRow(
                        title = formatLimit(minutes),
                        trailingContent = if (isSelected) ({ IconCheck() }) else null,
                        onClick = { onPick(minutes) },
                        modifier =
                            Modifier.semantics {
                                selected = isSelected
                                role = Role.RadioButton
                            },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
        },
    )
}

private val CHOICES = listOf(15, 30, 45, 60, 90, 120, 180, 240)

private fun formatLimit(minutes: Int): String =
    if (minutes < 60) {
        "$minutes min"
    } else {
        val hours = minutes / 60
        val rest = minutes % 60
        if (rest == 0) "$hours h" else "$hours h $rest min"
    }
