package com.vayunmathur.passwords.ui

import android.app.Activity
import android.content.Intent
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.provider.PendingIntentHandler
import com.vayunmathur.library.log.Log
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.domain.Cbor
import com.vayunmathur.passwords.platform.PasskeyUtils
import com.vayunmathur.passwords.platform.buildCreateResponseJson
import com.vayunmathur.passwords.platform.cable.WebAuthnAuthenticator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val TAG = "PasskeyAuthActivity"

internal suspend fun PasskeyAuthActivity.handlePasskeyCreate(repository: PasswordRepository) {
    val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) ?: run {
        Log.error(TAG, "No create credential request in intent")
        setResult(Activity.RESULT_CANCELED)
        return
    }
    val publicKeyRequest = request.callingRequest as? CreatePublicKeyCredentialRequest ?: run {
        Log.error(TAG, "Request is not a PublicKeyCredentialRequest")
        setResult(Activity.RESULT_CANCELED)
        return
    }

    // Privileged browsers provide clientDataHash directly; resolve origin first
    // so WebAuthn requests that omit optional rp.id can fall back to the host.
    val callingAppInfo = request.callingAppInfo
    val privilegedOrigin = PasskeyUtils.getPrivilegedOrigin(callingAppInfo, applicationContext)
    val isPrivileged = privilegedOrigin != null
    val origin = privilegedOrigin ?: PasskeyUtils.getAndroidOrigin(callingAppInfo)

    val json = JSONObject(publicKeyRequest.requestJson)
    val rp = json.getJSONObject("rp")
    val rpId = resolveCreateRpId(rp, privilegedOrigin)
    if (rpId.isBlank()) {
        Log.error(TAG, "Create request has no rp.id and no privileged origin host")
        setResult(Activity.RESULT_CANCELED)
        return
    }
    if (privilegedOrigin != null && !PasskeyUtils.isValidRpIdForOrigin(rpId, privilegedOrigin)) {
        Log.error(TAG, "Create rp.id=$rpId is not valid for privileged origin=$privilegedOrigin")
        setResult(Activity.RESULT_CANCELED)
        return
    }
    val rpName = rp.optString("name", rpId)
    val user = json.getJSONObject("user")
    val userId = user.getString("id")
    val userName = user.optString("name", "")
    val userDisplayName = user.optString("displayName", userName)
    val challenge = json.getString("challenge")

    // This authenticator only makes ES256 keys. Honouring a request that
    // does not offer alg -7 would persist a credential the relying party
    // then rejects; refuse before anything is generated or stored.
    if (!PasskeyUtils.supportsEs256(json)) {
        Log.error(TAG, "Create request offers no ES256 in pubKeyCredParams")
        setResult(Activity.RESULT_CANCELED)
        return
    }
    // excludeCredentials names credentials the relying party already has:
    // creating (and, via the shared helper, silently replacing) one of
    // them must not happen.
    val excludedIds = PasskeyUtils.credentialDescriptorIds(json, "excludeCredentials")
    if (excludedIds.isNotEmpty()) {
        val excluded = withContext(Dispatchers.IO) { repository.getPasskeysByRpId(rpId) }.any { stored ->
            excludedIds.any { PasskeyUtils.credentialIdsMatch(stored.credentialId, it) }
        }
        if (excluded) {
            Log.error(TAG, "Create request excludes an existing credential for rpId=$rpId")
            setResult(Activity.RESULT_CANCELED)
            return
        }
    }

    Log.dev(TAG, "Create passkey for rpId=$rpId, origin=$origin, privileged=$isPrivileged")

    // Generate the credential and persist it; both transports share this.
    val created = withContext(Dispatchers.IO) {
        WebAuthnAuthenticator.createCredential(
            rpId = rpId,
            rpName = rpName,
            // The request JSON carries the user handle already base64url-encoded; the shared
            // helper works in raw bytes and re-encodes when storing.
            userId = PasskeyUtils.decodeB64Url(userId),
            userName = userName,
            userDisplayName = userDisplayName,
            aaguid = PasskeyUtils.SAME_DEVICE_AAGUID,
            store = repository,
        )
    }
    val credentialIdB64 = PasskeyUtils.encodeB64Url(created.credentialId)

    // WebAuthn wraps the authenticator data in an attestationObject. Over CTAP the browser
    // builds this itself from the response fields, which is why the helper returns neither.
    val attestationObject = Cbor.encode(linkedMapOf<String, Any>(
        "fmt" to "none",
        "attStmt" to emptyMap<Any, Any>(),
        "authData" to created.authenticatorData,
    ))

    // For privileged browsers: use placeholder clientDataJSON (browser replaces it)
    // For Android apps: build our own clientDataJSON
    val clientDataJsonB64 = if (isPrivileged) {
        PasskeyUtils.encodeB64Url("<placeholder>".toByteArray())
    } else {
        val clientDataJson = JSONObject().apply {
            put("type", "webauthn.create")
            put("challenge", challenge)
            put("origin", origin)
            put("crossOrigin", false)
        }.toString()
        PasskeyUtils.encodeB64Url(clientDataJson.toByteArray())
    }

    // Validated before it crosses to the caller, same contract as the get
    // flow: malformed pieces throw and the activity answers RESULT_CANCELED
    // instead of handing the caller a malformed RESULT_OK.
    val responseJson = buildCreateResponseJson(
        credentialId = created.credentialId,
        attestationObject = attestationObject,
        publicKeySpki = created.publicKeySpki,
        authenticatorData = created.authenticatorData,
        clientDataJsonB64 = clientDataJsonB64,
    )

    Log.dev(TAG, "Passkey created successfully for rpId=$rpId, credId=$credentialIdB64")
    val credentialResponse = androidx.credentials.CreatePublicKeyCredentialResponse(responseJson)
    val result = Intent()
    PendingIntentHandler.setCreateCredentialResponse(result, credentialResponse)
    setResult(Activity.RESULT_OK, result)
}

/**
 * Resolves the relying party id for a WebAuthn create request: uses explicit
 * `rp.id` when non-blank, otherwise falls back to the privileged browser's
 * origin host per WebAuthn §5.4.2 (`rp.id` is optional).
 */
internal fun resolveCreateRpId(rp: JSONObject, privilegedOrigin: String?): String =
    rp.optString("id", "").ifBlank {
        privilegedOrigin?.let { runCatching { android.net.Uri.parse(it).host }.getOrNull() }.orEmpty()
    }
