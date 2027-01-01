@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.passwords.ui

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.core.net.toUri
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.provider.PendingIntentHandler
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.biometric.unlockDatabaseWithBiometrics
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.applyWindowHardening
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.data.VaultSession
import com.vayunmathur.passwords.platform.PasskeyCredentialService
import com.vayunmathur.passwords.platform.PasskeyUtils
import com.vayunmathur.passwords.platform.buildAssertionResponseJson
import com.vayunmathur.passwords.platform.buildGetCredentialResponse
import com.vayunmathur.passwords.platform.cable.WebAuthnAuthenticator
import com.vayunmathur.passwords.platform.passwordCredentialIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest

/** Passkey Auth Activity: a fragment activity implementation for passkey auth activity. */
class PasskeyAuthActivity : FragmentActivity() {
    private lateinit var repository: PasswordRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        applyWindowHardening(hideOverlayWindows = true, hideRecentsScreenshot = true)

        // This activity exists only to answer a caller's credential request;
        // any failure here (keystore, vault open, biometric plumbing) must
        // end as RESULT_CANCELED, never as a crash the caller sits behind.
        try {
            if (VaultSession.isUnlocked) {
                repository = PasswordRepository.get(applicationContext)
                proceedWithFlow()
            } else {
                unlockDatabaseWithBiometrics(
                    activity = this,
                    onSuccess = { passphrase ->
                        val unlocked =
                            runCatching {
                                VaultSession.unlockFromPassphrase(passphrase)
                                repository = PasswordRepository.get(applicationContext)
                            }
                        if (unlocked.isFailure) {
                            Log.error(TAG, "Unlock succeeded but vault setup failed", unlocked.exceptionOrNull())
                            setResult(RESULT_CANCELED)
                            finish()
                        } else {
                            lifecycleScope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        repository.migrateLegacyPlaintextIfNeeded()
                                    }
                                }.onFailure {
                                    Log.error(TAG, "Legacy vault migration failed", it)
                                }
                                proceedWithFlow()
                            }
                        }
                    },
                    onFailure = { message ->
                        message?.let { AppMessages.show(it) }
                        setResult(RESULT_CANCELED)
                        finish()
                    },
                )
            }
        } catch (expected: Throwable) {
            Log.error(TAG, "Passkey activity setup failed", expected)
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    private fun proceedWithFlow() {
        val flow = intent.getStringExtra(EXTRA_FLOW)
        // Repository work (SQLCipher Room open/read, key generation, signing)
        // runs on Dispatchers.IO inside each handler; this coroutine stays on
        // the main thread so setResult/finish keep their original ordering.
        // lifecycleScope cancels it in onDestroy, so a destroyed activity
        // never completes a ceremony late.
        lifecycleScope.launch {
            try {
                when (flow) {
                    FLOW_CREATE -> handlePasskeyCreate(repository)
                    FLOW_GET -> handleGet()
                    FLOW_PASSWORD -> handlePassword()
                    FLOW_UNLOCK -> handleUnlock()
                    else -> {
                        Log.error(TAG, "Unknown flow: $flow")
                        setResult(RESULT_CANCELED)
                    }
                }
            } catch (expected: CancellationException) {
                // Lifecycle cancellation (activity destroyed): not a flow
                // failure, so don't overwrite the result or finish again.
                throw expected
            } catch (expected: Throwable) {
                // Every flow failure — malformed requestJson (JSONException),
                // bad base64url user handle / stored credential id
                // (IllegalArgumentException), corrupt imported private key
                // (GeneralSecurityException), vault/SQLite/keystore failure,
                // a null or malformed CallingAppInfo, an unreadable
                // privileged-browser asset (IOException) — ends the same way:
                // RESULT_CANCELED in our process. Nothing may escape and
                // crash behind the caller's credential prompt.
                Log.error(TAG, "Error in passkey $flow flow", expected)
                setResult(RESULT_CANCELED)
            }
            finish()
        }
    }

    private data class ValidatedGetRequest(
        val providerRequest: androidx.credentials.provider.ProviderGetCredentialRequest,
        val passkey: com.vayunmathur.passwords.data.Passkey,
        val publicKeyOption: GetPublicKeyCredentialOption,
        val challenge: String,
        val privilegedOrigin: String?,
    )

    private suspend fun resolveValidatedGetRequest(): ValidatedGetRequest? {
        val providerRequest = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)
        val credentialId = intent.getStringExtra(EXTRA_CREDENTIAL_ID)
        if (providerRequest == null || credentialId == null) {
            Log.error(TAG, "Missing get credential request or credential ID in intent")
            return null
        }
        val passkey = withContext(Dispatchers.IO) { repository.getPasskeyByCredentialId(credentialId) }
        val publicKeyOption =
            providerRequest.credentialOptions
                .filterIsInstance<GetPublicKeyCredentialOption>()
                .firstOrNull()
        if (passkey == null || publicKeyOption == null) {
            Log.error(TAG, "Missing passkey or PublicKeyCredentialOption for get request")
            return null
        }
        val json = JSONObject(publicKeyOption.requestJson)
        val allowedIds = PasskeyUtils.credentialDescriptorIds(json, "allowCredentials")
        if (allowedIds.isNotEmpty() &&
            allowedIds.none { PasskeyUtils.credentialIdsMatch(passkey.credentialId, it) }
        ) {
            Log.error(TAG, "Selected credential is not in allowCredentials for rpId=${passkey.rpId}")
            return null
        }
        val privilegedOrigin = PasskeyUtils.getPrivilegedOrigin(providerRequest.callingAppInfo, applicationContext)
        val privilegedHost =
            privilegedOrigin?.let {
                runCatching {
                    android.net.Uri
                        .parse(it)
                        .host
                }.getOrNull()
            }
        val requestRpId = json.optString("rpId", "").ifBlank { privilegedHost.orEmpty() }
        val rpMismatch = requestRpId.isNotBlank() && !passkey.rpId.equals(requestRpId, ignoreCase = true)
        val originInvalid =
            privilegedOrigin != null && !PasskeyUtils.isValidRpIdForOrigin(passkey.rpId, privilegedOrigin)
        if (rpMismatch || originInvalid) {
            Log.error(TAG, "Passkey rpId=${passkey.rpId} failed RP/origin validation for requestRpId=$requestRpId")
            return null
        }
        return ValidatedGetRequest(
            providerRequest = providerRequest,
            passkey = passkey,
            publicKeyOption = publicKeyOption,
            challenge = json.getString("challenge"),
            privilegedOrigin = privilegedOrigin,
        )
    }

    private suspend fun handleGet() {
        val validated =
            resolveValidatedGetRequest() ?: run {
                setResult(RESULT_CANCELED)
                return
            }
        val providerRequest = validated.providerRequest
        val passkey = validated.passkey
        val publicKeyOption = validated.publicKeyOption
        val privilegedOrigin = validated.privilegedOrigin
        val isPrivileged = privilegedOrigin != null
        val origin = privilegedOrigin ?: PasskeyUtils.getAndroidOrigin(providerRequest.callingAppInfo)
        Log.dev(TAG, "Get passkey for rpId=${passkey.rpId}, origin=$origin, privileged=$isPrivileged")

        val clientDataJson =
            JSONObject()
                .apply {
                    put("type", "webauthn.get")
                    put("challenge", validated.challenge)
                    put("origin", origin)
                    put("crossOrigin", false)
                }.toString()

        val privilegedHash = if (isPrivileged) readPrivilegedHash(publicKeyOption) else null
        val (clientDataHash, clientDataJsonB64) = resolveGetClientData(clientDataJson, privilegedHash)

        val assertion =
            withContext(Dispatchers.IO) {
                WebAuthnAuthenticator.signAssertion(passkey, clientDataHash, repository)
            }

        // Validated + canonicalised before it crosses to the caller: id and
        // rawId are the same canonical base64url, userHandle likewise (or
        // omitted when blank). A stored id/handle that cannot be decoded
        // throws IllegalArgumentException here, which proceedWithFlow maps
        // to RESULT_CANCELED — never a malformed RESULT_OK for the caller's
        // (e.g. Vanadium's) parser to choke on. This also replaces the old
        // strict NO_PADDING android.util.Base64 decode, which rejected the
        // padded spellings credentialIdsMatch deliberately tolerates.
        val responseJson =
            buildAssertionResponseJson(
                passkey = passkey,
                authenticatorData = assertion.authenticatorData,
                signature = assertion.signature,
                clientDataJsonB64 = clientDataJsonB64,
            )

        Log.dev(TAG, "Passkey assertion successful for rpId=${passkey.rpId}")
        val credentialResponse = PublicKeyCredential(responseJson)
        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(
            result,
            androidx.credentials.GetCredentialResponse(credentialResponse),
            providerRequest,
        )
        setResult(RESULT_OK, result)
    }

    private fun readPrivilegedHash(option: GetPublicKeyCredentialOption): ByteArray? =
        try {
            // An empty hash is no hash: signing over it cannot verify, so let
            // the caller fall back to hashing its own clientDataJSON.
            option.clientDataHash?.takeIf { it.isNotEmpty() }
        } catch (expected: Exception) {
            // GetCredentialUnknownException / IllegalStateException from the
            // framework option, or anything else: no privileged hash is
            // available, which the caller already handles by falling back.
            Log.dev(TAG, "privileged clientDataHash unavailable", expected)
            null
        }

    private suspend fun handlePassword() {
        val providerRequest =
            PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: run {
                Log.error(TAG, "No get credential request in intent")
                setResult(RESULT_CANCELED)
                return
            }
        val passwordId = intent.getLongExtra(PasskeyCredentialService.EXTRA_PASSWORD_ID, -1)
        if (passwordId == -1L) {
            Log.error(TAG, "No password ID in intent")
            setResult(RESULT_CANCELED)
            return
        }
        val password = withContext(Dispatchers.IO) { repository.getPasswordById(passwordId) }
        if (password == null) {
            Log.error(TAG, "Password not found for id=$passwordId")
            setResult(RESULT_CANCELED)
            return
        }
        // Same identity the entry was offered under (username, else email):
        // an email-only row must not hand the caller a blank username.
        val credentialResponse =
            androidx.credentials.PasswordCredential(
                passwordCredentialIdentity(password),
                password.password,
            )
        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(
            result,
            androidx.credentials.GetCredentialResponse(credentialResponse),
            providerRequest,
        )
        setResult(RESULT_OK, result)
    }

    private suspend fun handleUnlock() {
        val request = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent)
        if (request == null) {
            Log.error(TAG, "No BeginGetCredentialRequest in unlock intent")
            setResult(RESULT_CANCELED)
            return
        }

        val fallbackRpId =
            runCatching {
                val info = request.callingAppInfo ?: return@runCatching null
                val origin = PasskeyUtils.getPrivilegedOrigin(info, applicationContext)
                origin?.toUri()?.host
            }.getOrNull()
        val response =
            withContext(Dispatchers.IO) {
                buildGetCredentialResponse(
                    applicationContext,
                    request.beginGetCredentialOptions,
                    repository,
                    fallbackRpId,
                )
            }

        val result = Intent()
        PendingIntentHandler.setBeginGetCredentialResponse(result, response)
        setResult(RESULT_OK, result)
    }

    /** Shared constants and helpers for PasskeyAuthActivity. */
    companion object {
        const val EXTRA_FLOW = "flow"
        const val EXTRA_CREDENTIAL_ID = "credential_id"
        const val FLOW_CREATE = "create"
        const val FLOW_GET = "get"
        const val FLOW_PASSWORD = "password"
        const val FLOW_UNLOCK = "unlock"
        private const val TAG = "PasskeyAuthActivity"

        /**
         * Pairs the hash signed in an assertion with the `clientDataJSON`
         * returned to the caller. Only emits `"<placeholder>"` when a
         * privileged browser actually supplied [privilegedHash]; when falling
         * back to our own [clientDataJson], both hash and JSON must match.
         */
        internal fun resolveGetClientData(
            clientDataJson: String,
            privilegedHash: ByteArray?,
        ): Pair<ByteArray, String> =
            if (privilegedHash != null) {
                privilegedHash to PasskeyUtils.encodeB64Url("<placeholder>".toByteArray())
            } else {
                val bytes = clientDataJson.toByteArray()
                MessageDigest.getInstance("SHA-256").digest(bytes) to PasskeyUtils.encodeB64Url(bytes)
            }
    }
}
