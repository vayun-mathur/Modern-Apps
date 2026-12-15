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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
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

/** Actions the PIN setup screen can take. */
data class PinSetupActions(
    val onSet: (String) -> Boolean,
    val onCancel: () -> Unit,
)

/**
 * First-run PIN creation (and later PIN change, after the old PIN passes [PinGateScreen]).
 *
 * Asks twice and only enables saving when both entries match and meet the length floor, so a
 * typo cannot lock the parent out of their own controls.
 */
@Composable
fun PinSetupScreen(
    actions: PinSetupActions,
    initialFirst: String = "",
    initialSecond: String = "",
) {
    // Deliberately remember, never rememberSaveable: entered PIN digits must never persist to SavedState.
    var first by remember { mutableStateOf(initialFirst) }
    var second by remember { mutableStateOf(initialSecond) }
    val mismatch = second.isNotEmpty() && first != second
    val ready = first.length >= SETUP_MIN_LENGTH && first == second
    val focusManager = LocalFocusManager.current
    val submit = {
        if (ready && actions.onSet(first)) {
            first = ""
            second = ""
        }
    }

    AppScaffold(
        title = stringResource(R.string.pin_setup_title),
    ) { pad ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(pad),
            maxWidth = PIN_SETUP_MAX_WIDTH,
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
                    stringResource(R.string.pin_setup_hint),
                    textAlign = TextAlign.Center,
                )
                OutlinedTextField(
                    value = first,
                    onValueChange = { first = it.filter(Char::isDigit).take(SETUP_MAX_LENGTH) },
                    modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
                    label = { Text(stringResource(R.string.pin_new_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Next,
                        ),
                    keyboardActions =
                        KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) },
                        ),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = second,
                    onValueChange = { second = it.filter(Char::isDigit).take(SETUP_MAX_LENGTH) },
                    modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
                    label = { Text(stringResource(R.string.pin_confirm_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    isError = mismatch,
                    supportingText =
                        if (mismatch) {
                            {
                                Text(
                                    text = stringResource(R.string.pin_mismatch),
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                        } else {
                            null
                        },
                    singleLine = true,
                )
                Button(
                    onClick = submit,
                    enabled = ready,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.save))
                }
                TextButton(
                    onClick = actions.onCancel,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    }
}

private const val SETUP_MIN_LENGTH = 4
private const val SETUP_MAX_LENGTH = 16
private val PIN_SETUP_MAX_WIDTH = 480.dp
