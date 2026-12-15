package com.vayunmathur.education.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.NavBackStack

/**
 * PIN gate shown as a dialog. Deliberately trivial for an adult, hard for a
 * young child. On success it replaces itself with the parent page.
 */
@Composable
fun ParentGatePage(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
) {
    ParentGateContent(
        onVerify = { pin -> viewModel.verifyPin(pin) },
        onCancel = { backStack.pop() },
        onSuccess = {
            backStack.pop()
            backStack.add(Route.Parent)
        },
    )
}

/** Stateless parent-gate content: PIN entry state stays inside the content. */
@Composable
internal fun ParentGateContent(
    onVerify: (String) -> Boolean,
    onCancel: () -> Unit,
    onSuccess: () -> Unit,
    initialPin: String = "",
    initialError: Boolean = false,
) {
    // Keep PIN in ephemeral memory only — never persist to SavedState.
    var pin by remember { mutableStateOf(initialPin) }
    var error by remember { mutableStateOf(initialError) }
    val submit = {
        if (pin.length >= 4) {
            if (onVerify(pin)) {
                onSuccess()
            } else {
                error = true
            }
        }
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        tonalElevation = 6.dp,
    ) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.grown_ups_only), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.enter_the_parent_pin_to_manage_settings),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = pin,
                onValueChange = {
                    if (it.length <= 6 && it.all(Char::isDigit)) {
                        pin = it
                        error = false
                    }
                },
                label = { Text(stringResource(R.string.pin)) },
                singleLine = true,
                isError = error,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
            if (error) {
                Text(
                    stringResource(R.string.incorrect_pin),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                Button(
                    onClick = submit,
                    enabled = pin.length >= 4,
                ) { Text(stringResource(R.string.enter)) }
            }
        }
    }
}
