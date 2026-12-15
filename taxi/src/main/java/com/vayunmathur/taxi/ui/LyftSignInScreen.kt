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
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.data.lyft.LyftTokenStore
import com.vayunmathur.taxi.network.lyft.LyftAuth
import com.vayunmathur.taxi.network.lyft.LyftAuthResult
import kotlinx.coroutines.launch

private val ChallengeSaver: Saver<LyftAuthResult.NeedsChallenge?, Any> = listSaver(
    save = { ch ->
        if (ch == null) emptyList() else listOf(ch.identifier, ch.hint, ch.description)
    },
    restore = { saved ->
        if (saved.size < 3) {
            null
        } else {
            val id = saved[0] ?: return@listSaver null
            LyftAuthResult.NeedsChallenge(
                identifier = id,
                hint = saved[1],
                description = saved[2],
            )
        }
    },
)

/**
 * Lyft sign-in, replicating the official app's phone + SMS grant natively
 * (`lyft-re/api-notes.md` §2). Lyft has no request signing and no TLS pinning, so unlike Uber
 * this does not need a WebView.
 */
@Composable
fun LyftSignInScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = remember { LyftTokenStore(context.applicationContext) }
    val sessionUuid = rememberSaveable { LyftAuth.newSessionUuid() }
    val signInSaveFailedMsg = stringResource(R.string.sign_in_save_failed)

    var phone by rememberSaveable { mutableStateOf("") }
    // Ephemeral SMS OTP stays strictly in memory (never written to SavedState).
    var code by remember { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var codeSent by rememberSaveable { mutableStateOf(false) }
    var challenge by rememberSaveable(stateSaver = ChallengeSaver) {
        mutableStateOf<LyftAuthResult.NeedsChallenge?>(null)
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var done by rememberSaveable { mutableStateOf(false) }

    suspend fun handle(
        result: LyftAuthResult,
        onSuccess: suspend (LyftAuthResult.Success) -> Unit,
    ) {
        try {
            when (result) {
                is LyftAuthResult.Success -> {
                    error = null
                    onSuccess(result)
                }
                is LyftAuthResult.NeedsChallenge -> {
                    challenge = result
                    error = result.description
                }
                is LyftAuthResult.NeedsWebChallenge ->
                    error = context.getString(R.string.lyft_web_challenge, result.url)
                is LyftAuthResult.Failed -> error = result.message
            }
        } finally {
            busy = false
        }
    }

    val canSubmit = !busy && phone.isNotBlank() &&
        (!codeSent || code.isNotBlank()) &&
        (challenge == null || email.isNotBlank())

    fun submit() {
        if (!canSubmit) return
        busy = true
        error = null
        scope.launch {
            if (!codeSent) {
                handle(LyftAuth.requestSmsCode(phone.trim())) {
                    codeSent = true
                }
            } else {
                val result = LyftAuth.verifySmsCode(
                    phoneNumber = phone.trim(),
                    code = code.trim(),
                    sessionUuid = sessionUuid,
                    email = email.trim().takeIf { it.isNotBlank() },
                )
                handle(result) { success ->
                    tokens.save(success.token)
                    if (tokens.isSignedIn()) {
                        done = true
                    } else {
                        error = signInSaveFailedMsg
                        AppMessages.show(signInSaveFailedMsg)
                    }
                }
            }
        }
    }

    LyftSignInContent(
        phone = phone,
        onPhoneChange = { phone = it },
        code = code,
        onCodeChange = { code = it },
        email = email,
        onEmailChange = { email = it },
        codeSent = codeSent,
        challenge = challenge,
        busy = busy,
        error = error,
        done = done,
        canSubmit = canSubmit,
        onSubmit = ::submit,
        onBack = onBack,
    )
}

@Composable
internal fun LyftSignInContent(
    phone: String,
    onPhoneChange: (String) -> Unit,
    code: String,
    onCodeChange: (String) -> Unit,
    email: String,
    onEmailChange: (String) -> Unit,
    codeSent: Boolean,
    challenge: LyftAuthResult.NeedsChallenge?,
    busy: Boolean,
    error: String?,
    done: Boolean,
    canSubmit: Boolean,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
) {
    AppScaffold(title = stringResource(R.string.provider_lyft), onNavigateBack = onBack) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            // The scaffold padding already includes the keyboard; scrolling is
            // what keeps the later fields and the submit button reachable once
            // that padding shrinks the column (challenge field, short windows).
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (done) {
                    Text(
                        stringResource(R.string.signed_in_as, phone.trim()),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.done))
                    }
                    return@Column
                }

                OutlinedTextField(
                    value = phone,
                    onValueChange = onPhoneChange,
                    label = { Text(stringResource(R.string.phone_number)) },
                    placeholder = { Text("+15551234567") },
                    singleLine = true,
                    enabled = !codeSent && !busy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Phone,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (codeSent) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = onCodeChange,
                        label = { Text(stringResource(R.string.verification_code)) },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = if (challenge != null) ImeAction.Next else ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                challenge?.let { pending ->
                    OutlinedTextField(
                        value = email,
                        onValueChange = onEmailChange,
                        label = { Text(stringResource(R.string.account_email)) },
                        placeholder = { pending.hint?.let { Text(it) } },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Email,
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
                        stringResource(
                            if (codeSent) R.string.verify else R.string.send_code,
                        ),
                    )
                }

                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }
}
