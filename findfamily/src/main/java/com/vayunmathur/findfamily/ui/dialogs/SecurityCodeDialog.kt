package com.vayunmathur.findfamily.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.network.Networking

/** Safety number for a connection; identical on both devices (spec section 2). */
@Composable
fun SecurityCodeDialog(user: User, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(user.id) { code = Networking.securityCode(user) }
    SecurityCodeContent(code, user.name, onDismiss)
}

/** Stateless security-code content for previews. */
@Composable
internal fun SecurityCodeContent(code: String?, name: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.security_code_title)) },
        text = { Text(code?.let { stringResource(R.string.security_code_body, name, it) }
            ?: stringResource(R.string.security_code_unavailable, name)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.done)) } }
    )
}
