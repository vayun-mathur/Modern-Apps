package com.vayunmathur.parentalcontrols.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.library.ui.R as UiR

/** Actions the PIN challenge screen can take. */
data class PinGateActions(
    val onVerify: (String) -> Boolean,
    val onCancel: () -> Unit,
)

/**
 * The challenge shown before any imposed-enforcement surface.
 *
 * Stateless except for the in-progress entry: verification itself lives in the host, which
 * owns the [ParentPin] and decides what unlocking means (open an editor, grant a bonus,
 * dismiss a lock screen). Wrong entries show the remaining-attempts hint via [error]; a
 * lockout disables the field until it lapses.
 */
@Composable
fun PinGateScreen(
    error: String?,
    lockedOut: Boolean,
    actions: PinGateActions,
) {
    // Deliberately remember, never rememberSaveable: entered PIN digits must never persist to SavedState.
    var entry by remember { mutableStateOf("") }
    val canUnlock = entry.length >= MIN_PIN_LENGTH && !lockedOut
    val submit = {
        if (canUnlock && actions.onVerify(entry)) entry = ""
    }

    AppScaffold(
        title = stringResource(R.string.pin_title),
    ) { pad ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(pad),
            maxWidth = PIN_SURFACE_MAX_WIDTH,
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                Text(
                    stringResource(R.string.pin_challenge_hint),
                    textAlign = TextAlign.Center,
                )
                OutlinedTextField(
                    value = entry,
                    onValueChange = { entry = it.filter(Char::isDigit).take(MAX_PIN_LENGTH) },
                    modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
                    label = { Text(stringResource(R.string.pin_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    enabled = !lockedOut,
                    isError = error != null,
                    supportingText =
                        error?.let { message ->
                            {
                                Text(
                                    text = message,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                                )
                            }
                        },
                    singleLine = true,
                )
                Button(
                    onClick = submit,
                    enabled = canUnlock,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.pin_unlock))
                }
                TextButton(
                    onClick = actions.onCancel,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(UiR.string.cancel))
                }
            }
        }
    }
}

private const val MIN_PIN_LENGTH = 4
private const val MAX_PIN_LENGTH = 16
private val PIN_SURFACE_MAX_WIDTH = 480.dp
