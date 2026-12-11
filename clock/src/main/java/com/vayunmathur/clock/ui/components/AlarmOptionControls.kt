package com.vayunmathur.clock.ui.components

import android.media.RingtoneManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.clock.R
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.ringtoneTitle
import com.vayunmathur.library.ui.R as UiR

val SNOOZE_OPTIONS = listOf(1, 5, 10, 15, 20, 30)
val GRADUAL_OPTIONS = listOf(0, 5, 15, 30, 60)

fun gradualLabel(
    context: android.content.Context,
    seconds: Int,
): String = if (seconds <= 0) context.getString(UiR.string.off) else "${seconds}s"

@Composable
fun AlarmOptionControls(
    ringtoneUri: String?,
    vibrate: Boolean,
    snoozeMinutes: Int,
    gradualVolumeSeconds: Int,
    onRingtoneClick: () -> Unit,
    onVibrateChange: (Boolean) -> Unit,
    onSnoozeChange: (Int) -> Unit,
    onGradualChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val soundLabel = stringResource(R.string.sound)
    val snoozeLabel = stringResource(R.string.snooze_length)
    val gradualOptionLabel = stringResource(R.string.gradually_increase_volume)
    val resolvedRingtone =
        remember(context, ringtoneUri) {
            ringtoneTitle(context, ringtoneUri, RingtoneManager.TYPE_ALARM)
        }
    val soundDescription = stringResource(R.string.cd_option_value, soundLabel, resolvedRingtone)
    val snoozeValue = stringResource(R.string.snooze_minutes_format, snoozeMinutes)
    val gradualValue = gradualLabel(context, gradualVolumeSeconds)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OptionRow(label = soundLabel) {
            TextButton(
                onClick = onRingtoneClick,
                modifier = Modifier.semantics { contentDescription = soundDescription },
            ) {
                Text(
                    resolvedRingtone,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = vibrate,
                        role = Role.Switch,
                        onValueChange = onVibrateChange,
                    ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.vibrate),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Switch(checked = vibrate, onCheckedChange = null)
        }
        OptionRow(label = snoozeLabel) {
            OptionDropdown(
                label = snoozeLabel,
                value = snoozeValue,
                options = SNOOZE_OPTIONS.map { it to context.getString(R.string.snooze_minutes_format, it) },
                onSelect = onSnoozeChange,
            )
        }
        OptionRow(label = gradualOptionLabel) {
            OptionDropdown(
                label = gradualOptionLabel,
                value = gradualValue,
                options = GRADUAL_OPTIONS.map { it to gradualLabel(context, it) },
                onSelect = onGradualChange,
            )
        }
    }
}

@Composable
private fun OptionRow(
    label: String,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        trailing()
    }
}

@Composable
private fun OptionDropdown(
    label: String,
    value: String,
    options: List<Pair<Int, String>>,
    onSelect: (Int) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val buttonDescription = stringResource(R.string.cd_option_value, label, value)
    Box {
        TextButton(
            onClick = { expanded = true },
            modifier = Modifier.semantics { contentDescription = buttonDescription },
        ) {
            Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (key, text) ->
                SelectableDropdownMenuItem(
                    selected = text == value,
                    onClick = {
                        expanded = false
                        onSelect(key)
                    },
                    text = { Text(text) },
                    selectedLeadingIcon = { IconCheck() },
                )
            }
        }
    }
}
