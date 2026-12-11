package com.vayunmathur.clock.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.clock.platform.ClockViewModel
import com.vayunmathur.clock.ui.components.sendTimerNotification
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.NavBackStack
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import com.vayunmathur.library.ui.R as UiR

@Composable
fun NewTimerDialog(
    backStack: NavBackStack<Route>,
    clockViewModel: ClockViewModel,
    initialLengthSeconds: Int? = null,
    initialMessage: String? = null,
) {
    val context = LocalContext.current
    NewTimerDialogContent(
        initialName = initialMessage ?: "",
        initialLengthSeconds = initialLengthSeconds,
        onDismiss = { backStack.pop() },
        onConfirm = { name, h, m, s ->
            val duration = h.hours + m.minutes + s.seconds
            val timer =
                Timer(
                    true,
                    name,
                    Clock.System.now(),
                    duration,
                    duration,
                    remainingStartElapsedRealtime =
                        com.vayunmathur.clock.platform.DualTimeBase
                            .elapsedRealtimeMs(),
                )
            clockViewModel.upsert(timer) {
                sendTimerNotification(context, timer.copy(id = it), true)
            }
            backStack.pop()
        },
    )
}

/**
 * The new-timer dialog itself, stateless apart from the label and duration
 * fields (dialog-local input, like a rename field): the initial values are
 * passed in and the confirmed label plus hours/minutes/seconds are reported
 * through a callback, so the dialog renders identically from the route entry
 * (in [NewTimerDialog]) or from literal fixtures (the `src/screenshotTest`
 * capture for `Route.NewTimerDialog`). Creating and persisting the timer and
 * posting its notification stay in [NewTimerDialog].
 */
@Composable
internal fun NewTimerDialogContent(
    initialName: String,
    initialLengthSeconds: Int?,
    onDismiss: () -> Unit,
    onConfirm: (name: String, hours: Int, minutes: Int, seconds: Int) -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }

    // Internal state is just the raw digits (up to 6)
    var timeInput by rememberSaveable(initialLengthSeconds) {
        mutableStateOf(
            initialLengthSeconds?.takeIf { it > 0 }?.let { raw ->
                val clamped = raw.coerceAtMost(99 * 3600 + 59 * 60 + 59)
                val h = clamped / 3600
                val m = (clamped % 3600) / 60
                val s = clamped % 60
                "%02d%02d%02d".format(h, m, s).trimStart('0')
            } ?: "",
        )
    }
    val canSubmit = timeInput.isNotEmpty() && timeInput.any { it != '0' }
    val submit: () -> Unit = {
        val padded = timeInput.padStart(6, '0')
        val h = padded.substring(0, 2).toIntOrNull() ?: 0
        val m = padded.substring(2, 4).toIntOrNull() ?: 0
        val s = padded.substring(4, 6).toIntOrNull() ?: 0
        if (h > 0 || m > 0 || s > 0) {
            onConfirm(name.trim(), h, m, s)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.label_new_timer)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.field_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(R.string.timer_name_optional)) },
                        singleLine = true,
                        keyboardOptions =
                            KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = ImeAction.Next,
                            ),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.label_timer),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    OutlinedTextField(
                        value = timeInput,
                        onValueChange = { input ->
                            val digits = input.filter { it.isDigit() }
                            if (digits.length <= 6) {
                                timeInput = digits.trimStart('0')
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                        keyboardActions = KeyboardActions(onDone = { if (canSubmit) submit() }),
                        visualTransformation = TimeVisualTransformation(),
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = submit,
                enabled = canSubmit,
            ) {
                Text(stringResource(UiR.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}

/** Formats up to six raw digits as an hh:mm:ss display string for the new-timer field. */
class TimeVisualTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text.padStart(6, '0')
        val out = "${raw.substring(0, 2)}:${raw.substring(2, 4)}:${raw.substring(4, 6)}"

        val offsetMapping =
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int): Int = 8

                override fun transformedToOriginal(offset: Int): Int = text.text.length
            }

        return TransformedText(AnnotatedString(out), offsetMapping)
    }
}
