package com.vayunmathur.games.chess.intents

import android.content.Intent
import android.net.Uri

/**
 * Validated contract for the exported Lichess OAuth PKCE redirect (`modernapps://lichess-callback`).
 *
 * Every external `Intent` entering `MainActivity` passes through [from] before auth code
 * consumes any query parameter: scheme, host, authority, path, action, and parameter bounds are
 * checked once here so malformed or foreign intents are dropped cleanly.
 */
sealed interface LichessOAuthRedirect {
    /** Successful authorization callback carrying the authorization [code] and CSRF [state]. */
    data class Success(
        val code: String,
        val state: String,
    ) : LichessOAuthRedirect

    /** Authorization denial or server error (e.g. `error=access_denied`) on our callback URI. */
    data class Error(
        val error: String,
        val state: String?,
    ) : LichessOAuthRedirect

    /** Validation constants and parser for incoming OAuth callback intents. */
    companion object {
        const val SCHEME = "modernapps"
        const val HOST = "lichess-callback"
        private const val MAX_PARAM_LENGTH = 512

        /**
         * Validates [intent] against the `modernapps://lichess-callback` contract, returning null
         * for unrelated or malformed intents.
         */
        fun from(intent: Intent): LichessOAuthRedirect? {
            val action = intent.action
            val uri = intent.data
            val validAction = action == null || action == Intent.ACTION_VIEW
            if (!validAction || uri == null || !matchesCallbackUri(uri)) return null
            val error = boundedParam(uri, "error")
            val state = boundedParam(uri, "state")
            if (error != null) return Error(error = error, state = state)
            val code = boundedParam(uri, "code")
            return if (code != null && state != null) Success(code = code, state = state) else null
        }

        private fun boundedParam(
            uri: Uri,
            name: String,
        ): String? = uri.getQueryParameter(name)?.takeIf { it.isNotBlank() && it.length <= MAX_PARAM_LENGTH }

        private fun matchesCallbackUri(uri: Uri): Boolean {
            if (uri.scheme != SCHEME || uri.host != HOST) return false
            if (uri.port != -1 || uri.userInfo != null) return false
            val path = uri.path
            return path.isNullOrEmpty() || path == "/"
        }
    }
}
