package com.vayunmathur.taxi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.network.uber.UberAuth
import com.vayunmathur.taxi.network.uber.UberAuthResult
import kotlinx.coroutines.launch

/**
 * Native Uber sign-in driving the silkscreen form machine directly (no WebView).
 *
 * Whether this can complete depends on whether Uber's server enforces the `deviceData`
 * fingerprint that `libse_loader.so` normally supplies; we cannot produce it. [onUseWebView]
 * is the fallback for when it doesn't.
 */
@Composable
fun UberSignInScreen(onBack: () -> Unit, onUseWebView: () -> Unit) {
    val scope = rememberCoroutineScope()

    var countryCode by rememberSaveable { mutableStateOf("1") }
    var phone by rememberSaveable { mutableStateOf("") }
    // Ephemeral SMS OTP and silkscreen auth session id stay strictly in memory.
    var code by remember { mutableStateOf("") }
    var sessionId by remember { mutableStateOf<String?>(null) }
    var screenType by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun handle(result: UberAuthResult) {
        busy = false
        when (result) {
            is UberAuthResult.NextScreen -> {
                error = null
                sessionId = result.sessionId
                screenType = result.screenType
            }
            is UberAuthResult.Failed -> error = result.message
        }
    }

    val canSubmit = !busy &&
        countryCode.isNotBlank() &&
        phone.isNotBlank() &&
        (sessionId == null || code.isNotBlank())

    fun submit() {
        if (!canSubmit) return
        busy = true
        error = null
        scope.launch {
            val current = sessionId
            handle(
                if (current == null) {
                    UberAuth.startPhoneLogin(countryCode.trim(), phone.trim())
                } else {
                    UberAuth.submitSmsOtp(current, code.trim())
                },
            )
        }
    }

    UberSignInContent(
        countryCode = countryCode,
        onCountryCodeChange = { countryCode = it },
        phone = phone,
        onPhoneChange = { phone = it },
        code = code,
        onCodeChange = { code = it },
        sessionId = sessionId,
        screenType = screenType,
        busy = busy,
        error = error,
        canSubmit = canSubmit,
        onSubmit = ::submit,
        onUseWebView = onUseWebView,
        onBack = onBack,
    )
}

@Composable
internal fun UberSignInContent(
    countryCode: String,
    onCountryCodeChange: (String) -> Unit,
    phone: String,
    onPhoneChange: (String) -> Unit,
    code: String,
    onCodeChange: (String) -> Unit,
    sessionId: String?,
    screenType: String?,
    busy: Boolean,
    error: String?,
    canSubmit: Boolean,
    onSubmit: () -> Unit,
    onUseWebView: () -> Unit,
    onBack: () -> Unit,
) {
    AppScaffold(title = stringResource(R.string.provider_uber), onNavigateBack = onBack) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            // The scaffold padding already includes the keyboard; scrolling is
            // what keeps the code field, submit and WebView-fallback buttons
            // reachable once that padding shrinks the column.
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = countryCode,
                    onValueChange = onCountryCodeChange,
                    label = { Text(stringResource(R.string.country_code)) },
                    singleLine = true,
                    enabled = sessionId == null && !busy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Phone,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = onPhoneChange,
                    label = { Text(stringResource(R.string.phone_number)) },
                    placeholder = { Text("2135551234") },
                    singleLine = true,
                    enabled = sessionId == null && !busy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Phone,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (sessionId != null) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = onCodeChange,
                        label = { Text(stringResource(R.string.verification_code)) },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Button(
                    onClick = onSubmit,
                    enabled = canSubmit,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(if (sessionId == null) R.string.send_code else R.string.verify),
                    )
                }

                screenType?.let {
                    Text(
                        stringResource(R.string.uber_next_screen, it),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                OutlinedButton(onClick = onUseWebView, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.uber_use_webview))
                }
            }
        }
    }
}
