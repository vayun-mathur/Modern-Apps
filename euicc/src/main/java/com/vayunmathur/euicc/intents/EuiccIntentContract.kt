package com.vayunmathur.euicc.intents

import android.content.Intent
import android.net.Uri
import com.vayunmathur.euicc.Route
import com.vayunmathur.library.intents.euicc.EsimLink

/**
 * Validated IPC contract for all exported `:euicc` entry points
 * (`AddEsimActivity`, `LuiActivity`, and `EuiccManagerService` inputs).
 *
 * Untrusted third-party apps can reach `AddEsimActivity` without permission
 * via `ACTION_VIEW` universal links or `lpa:` URIs. Every external payload is
 * length-bounded, stripped of control characters, checked for expected scheme
 * and authority, and structurally validated as an SGP.22 format-1 activation
 * code before entering the download flow.
 */
object EuiccIntentContract {
    /** Maximum accepted activation code length to prevent oversized IPC payloads. */
    const val MAX_ACTIVATION_CODE_LENGTH = 512

    /** Maximum SGP.22 profile nickname length. */
    const val MAX_NICKNAME_LENGTH = 64

    /** Maximum ICCID length (raw hex or display digits). */
    const val MAX_ICCID_LENGTH = 32

    private const val LPA_SCHEME = "lpa"
    private const val LPA_PREFIX = "lpa:"
    private const val FORMAT_VERSION_1 = "1"
    private const val MIN_ACTIVATION_PARTS = 3
    private const val MAX_PORT = 65_535
    private const val MIN_PRINTABLE_ASCII = 0x20
    private const val ASCII_DEL = 0x7F

    /** Validated start target for [com.vayunmathur.euicc.platform.AddEsimActivity]. */
    sealed interface AddEsimRequest {
        /** Validated SGP.22 activation code ready for the download screen. */
        data class Download(
            val activationCode: String,
        ) : AddEsimRequest

        /** Fallback when no valid activation code was supplied. */
        data object OpenChooser : AddEsimRequest
    }

    /**
     * Parses an incoming [intent] for [com.vayunmathur.euicc.platform.AddEsimActivity].
     *
     * Accepts only `ACTION_VIEW` intents carrying either:
     * - the canonical HTTPS universal link (`https://esimsetup.android.com/esim_qrcode_provisioning?carddata=...`), or
     * - an `lpa:` URI whose scheme-specific part is a structurally valid SGP.22 format-1 activation code.
     *
     * Any missing, malformed, or foreign-host input resolves safely to [AddEsimRequest.OpenChooser].
     */
    fun parseAddEsimIntent(intent: Intent?): AddEsimRequest {
        if (intent == null || intent.action != Intent.ACTION_VIEW) {
            return AddEsimRequest.OpenChooser
        }
        val data = intent.data ?: return AddEsimRequest.OpenChooser
        val rawCode = extractActivationCode(data) ?: return AddEsimRequest.OpenChooser
        val sanitized = sanitizeActivationCode(rawCode) ?: return AddEsimRequest.OpenChooser
        return if (isValidExternalActivationCode(sanitized)) {
            AddEsimRequest.Download(sanitized)
        } else {
            AddEsimRequest.OpenChooser
        }
    }

    /**
     * Parses an incoming platform [intent] for [com.vayunmathur.euicc.platform.LuiActivity].
     *
     * `LuiActivity` is gated by `BIND_EUICC_SERVICE` and always lands on the
     * profile list ([Route.Home]), where the user can manage existing eSIMs or
     * add a new one.
     */
    fun parseLuiIntent(intent: Intent?): Route {
        val action = intent?.action
        return when (action) {
            ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS,
            ACTION_PROVISION_EMBEDDED_SUBSCRIPTION,
            null,
            -> Route.Home
            else -> Route.Home
        }
    }

    /**
     * Trims and bounds a raw activation code, rejecting blank, oversized, or
     * control-character-bearing strings.
     */
    fun sanitizeActivationCode(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > MAX_ACTIVATION_CODE_LENGTH) return null
        if (trimmed.any { isControlChar(it) }) return null
        return trimmed
    }

    /**
     * Strict SGP.22 format-1 validation for untrusted external activation codes
     * (`[LPA:]1$<smdp-host[:port]>$<matchingId>[$<oid>[$<ccFlag>]]`).
     */
    fun isValidExternalActivationCode(code: String): Boolean {
        val sanitized = sanitizeActivationCode(code) ?: return false
        val body =
            if (sanitized.startsWith(LPA_PREFIX, ignoreCase = true)) {
                sanitized.substring(LPA_PREFIX.length)
            } else {
                sanitized
            }
        val parts = body.split('$')
        if (parts.size < MIN_ACTIVATION_PARTS) return false
        if (parts[0].trim() != FORMAT_VERSION_1) return false
        val smdp = parts[1].trim()
        val matchingId = parts[2].trim()
        if (!isPlausibleSmdpHost(smdp) || !isValidMatchingId(matchingId)) return false
        val ccFlag = parts.getOrNull(CC_FLAG_INDEX)?.trim()
        return ccFlag.isNullOrEmpty() || ccFlag == "0" || ccFlag == "1"
    }

    /** Validates and trims an ICCID supplied over Binder IPC. */
    fun sanitizeIccid(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > MAX_ICCID_LENGTH) return null
        if (!trimmed.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) return null
        return trimmed
    }

    /** Sanitizes a profile nickname supplied over Binder IPC. */
    fun sanitizeNickname(raw: String?): String =
        raw
            .orEmpty()
            .filterNot { isControlChar(it) }
            .trim()
            .take(MAX_NICKNAME_LENGTH)

    private fun extractActivationCode(data: Uri): String? {
        val scheme = data.scheme ?: return null
        return when {
            scheme.equals(LPA_SCHEME, ignoreCase = true) -> data.schemeSpecificPart
            scheme.equals(EsimLink.SCHEME, ignoreCase = true) -> extractUniversalLinkCode(data)
            else -> null
        }
    }

    private fun extractUniversalLinkCode(data: Uri): String? {
        if (!data.isHierarchical) return null
        if (!data.host.equals(EsimLink.HOST, ignoreCase = true)) return null
        if (data.path != EsimLink.PATH) return null
        return try {
            data.getQueryParameter(EsimLink.CARDDATA_PARAM)
        } catch (_: UnsupportedOperationException) {
            null
        }
    }

    private fun isPlausibleSmdpHost(smdp: String): Boolean {
        if (smdp.isEmpty() || hasForbiddenHostChars(smdp)) return false
        val colonIndex = smdp.indexOf(':')
        if (colonIndex < 0) return isValidHostname(smdp)
        val host = smdp.substring(0, colonIndex)
        val port = smdp.substring(colonIndex + 1)
        return isValidHostname(host) && isValidPort(port)
    }

    private fun hasForbiddenHostChars(smdp: String): Boolean =
        smdp.any { it.isWhitespace() || isControlChar(it) || it in FORBIDDEN_HOST_CHARS }

    private fun isValidPort(portText: String): Boolean {
        if (portText.isEmpty() || !portText.all { it.isDigit() }) return false
        val port = portText.toIntOrNull() ?: return false
        return port in 1..MAX_PORT
    }

    private fun isValidHostname(host: String): Boolean {
        if (host.isEmpty() || '.' !in host || ".." in host) return false
        if (host.first() in HOST_EDGE_CHARS || host.last() in HOST_EDGE_CHARS) return false
        return host.all { it.isLetterOrDigit() || it == '-' || it == '.' }
    }

    private fun isValidMatchingId(matchingId: String): Boolean =
        matchingId.isNotEmpty() && matchingId.all { it.isLetterOrDigit() || it == '-' }

    private fun isControlChar(ch: Char): Boolean = ch.code < MIN_PRINTABLE_ASCII || ch.code == ASCII_DEL

    private const val CC_FLAG_INDEX = 4
    private const val FORBIDDEN_HOST_CHARS = "/@?#"
    private const val HOST_EDGE_CHARS = ".-"
    private const val ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS =
        "android.service.euicc.action.MANAGE_EMBEDDED_SUBSCRIPTIONS"
    private const val ACTION_PROVISION_EMBEDDED_SUBSCRIPTION =
        "android.service.euicc.action.PROVISION_EMBEDDED_SUBSCRIPTION"
}
