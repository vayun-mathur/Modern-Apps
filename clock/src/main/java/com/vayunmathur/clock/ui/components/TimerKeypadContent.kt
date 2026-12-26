package com.vayunmathur.clock.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.vayunmathur.clock.R
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@Composable
fun TimerKeypadContent(
    paddingValues: PaddingValues,
    onStart: (Duration, String) -> Unit,
    onCancel: () -> Unit,
    showCancel: Boolean,
    initialInput: String = "",
) {
    var input by rememberSaveable(initialInput) { mutableStateOf(initialInput) }
    var timerName by rememberSaveable { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    val sideBySide = isExpandedWidth() || isCompactHeight()

    val padded = input.padStart(6, '0')
    val hoursText = padded.substring(0, 2)
    val minutesText = padded.substring(2, 4)
    val secondsText = padded.substring(4, 6)
    val displayDesc =
        stringResource(
            R.string.cd_timer_keypad_display,
            hoursText,
            minutesText,
            secondsText,
        )
    val duration =
        remember(input) {
            val h = hoursText.toIntOrNull() ?: 0
            val m = minutesText.toIntOrNull() ?: 0
            val s = secondsText.toIntOrNull() ?: 0
            h.hours + m.minutes + s.seconds
        }
    val appendDigits: (String) -> Unit = { input = (input + it).takeLast(6).trimStart('0') }
    val backspaceDesc = stringResource(R.string.cd_backspace)
    val cancelDesc = stringResource(R.string.cd_cancel_new_timer)
    val startDesc = stringResource(R.string.cd_start_timer)

    val displayAndName: @Composable () -> Unit = {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.Center,
                modifier =
                    Modifier.semantics(mergeDescendants = true) {
                        contentDescription = displayDesc
                        liveRegion = LiveRegionMode.Polite
                    },
            ) {
                TimeUnitDisplay(hoursText, "h", input.length >= 5)
                Spacer(Modifier.width(8.dp))
                TimeUnitDisplay(minutesText, "m", input.length >= 3)
                Spacer(Modifier.width(8.dp))
                TimeUnitDisplay(secondsText, "s", input.isNotEmpty())
            }

            OutlinedTextField(
                value = timerName,
                onValueChange = { timerName = it },
                modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.timer_name_optional)) },
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            )
        }
    }

    val keypadAndControls: @Composable () -> Unit = {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                KeypadRow("1", "2", "3", appendDigits)
                KeypadRow("4", "5", "6", appendDigits)
                KeypadRow("7", "8", "9", appendDigits)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    KeypadButton("00", Modifier.weight(1f)) { appendDigits("00") }
                    KeypadButton("0", Modifier.weight(1f)) { appendDigits("0") }
                    KeypadButton(
                        text = "\u232B",
                        modifier = Modifier.weight(1f),
                        contentDescription = backspaceDesc,
                    ) { input = input.dropLast(1) }
                }
            }

            Box(modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth()) {
                if (showCancel) {
                    IconButton(
                        onClick = {
                            input = ""
                            timerName = ""
                            onCancel()
                        },
                        modifier =
                            Modifier
                                .align(Alignment.CenterStart)
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .semantics { contentDescription = cancelDesc },
                    ) { IconClose() }
                }
                IconButton(
                    onClick = {
                        if (duration.inWholeSeconds > 0) {
                            val submittedName = timerName.trim()
                            input = ""
                            timerName = ""
                            onStart(duration, submittedName)
                        }
                    },
                    enabled = duration.inWholeSeconds > 0,
                    modifier =
                        Modifier
                            .align(Alignment.Center)
                            .size(80.dp)
                            .clip(CircleShape)
                            .background(
                                if (duration.inWholeSeconds > 0) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                            ).semantics { contentDescription = startDesc },
                ) {
                    IconPlay(
                        tint =
                            if (duration.inWholeSeconds > 0) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                            },
                    )
                }
            }
        }
    }

    if (sideBySide) {
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(paddingValues)
                    .padding(horizontal = 32.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { displayAndName() }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { keypadAndControls() }
        }
    } else {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(paddingValues)
                    .padding(horizontal = 32.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            displayAndName()
            keypadAndControls()
        }
    }
}
