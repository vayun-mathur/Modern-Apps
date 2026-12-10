package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.R

/**
 * Username/password fields for a JS addon's sign-in form: side by side on
 * wide layouts, stacked on compact ones. Both carry autofill content types
 * so password managers can offer and save streaming credentials.
 */
@Composable
fun AddonCredentialFields(
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    wide: Boolean,
    onSubmit: () -> Unit = {},
) {
    val usernameField: @Composable (Modifier) -> Unit = { modifier ->
        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            modifier = modifier.semantics { contentType = ContentType.Username },
            singleLine = true,
            label = { Text(stringResource(R.string.username_or_email)) },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
        )
    }
    val passwordField: @Composable (Modifier) -> Unit = { modifier ->
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            modifier = modifier.semantics { contentType = ContentType.Password },
            singleLine = true,
            label = { Text(stringResource(R.string.password)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        )
    }
    if (wide) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            usernameField(Modifier.weight(1f))
            passwordField(Modifier.weight(1f))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            usernameField(Modifier.fillMaxWidth())
            passwordField(Modifier.fillMaxWidth())
        }
    }
}
