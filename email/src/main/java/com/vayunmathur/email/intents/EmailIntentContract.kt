package com.vayunmathur.email.intents

import android.content.Context
import android.content.Intent
import android.net.MailTo
import android.net.Uri
import android.provider.OpenableColumns
import com.vayunmathur.email.platform.WearOpenTarget
import com.vayunmathur.email.platform.parseWearOpenId
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import java.io.File
import java.io.IOException

/** Validated external action parsed from an incoming [com.vayunmathur.email.MainActivity] intent. */
internal sealed interface ParsedExternalIntent {
    /** Open a specific conversation thread. */
    data class OpenThread(
        val accountEmail: String,
        val threadId: String,
    ) : ParsedExternalIntent

    /** Open a message selected on the paired watch. */
    data class WearOpen(
        val target: WearOpenTarget,
    ) : ParsedExternalIntent

    /** Open a blank composer screen. */
    data object OpenComposer : ParsedExternalIntent

    /** Open the composer pre-populated from a `mailto:` or `ACTION_SEND` share intent. */
    data class ShareCompose(
        val to: String,
        val cc: String,
        val subject: String,
        val body: String,
    ) : ParsedExternalIntent
}

/**
 * Validated input contract for every exported entry point in `:email`:
 * `MainActivity` (`VIEW` `.eml`, `SEND`/`SENDTO`/`mailto:`, notification and
 * watch deep links), `OAuthActivity` redirect URIs, `BootReceiver` actions,
 * `SearchIntent` queries, and outbound unsubscribe HTTP(S) URLs.
 */
internal object EmailIntentContract {
    private const val TAG = "EmailIntentContract"
    private const val OAUTH_SCHEME = "com.vayunmathur.email"
    private const val OAUTH_HOST = "oauth"
    private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    private const val MAX_HEADER_CHARS = 2_000
    private const val MAX_BODY_CHARS = 250_000
    private const val MAX_SEARCH_QUERY_CHARS = 256
    private const val MAX_URI_CHARS = 4_096

    private val HEADER_UNSAFE_CHARS = Regex("[\\r\\n\\u0000]")
    private val CONTROL_CHARS = Regex("[\\u0000-\\u001F\\u007F]")
    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1", "[::1]")

    /**
     * Validate an external `ACTION_VIEW` `.eml` intent.
     *
     * Rejects non-`content`/`file` schemes, our own `FileProvider` authority,
     * and `file://` URIs pointing into the app's private data directory so an
     * external caller cannot coerce the viewer into reading internal files.
     */
    fun parseEmlView(
        context: Context,
        intent: Intent,
    ): String? {
        if (intent.action != Intent.ACTION_VIEW) return null
        val dataUri = intent.data ?: return null
        val uriStr = dataUri.toString()
        if (uriStr.length > MAX_URI_CHARS) return null
        if (!isAllowedExternalEmlUri(context, dataUri)) {
            Log.status(TAG, "Rejected unsafe EML URI scheme=${dataUri.scheme} authority=${dataUri.authority}")
            return null
        }
        if (!looksLikeEml(context, intent, dataUri)) return null
        return uriStr
    }

    /** Parse and sanitize deep-link, watch-open, compose, and share intents for `MainActivity`. */
    fun parseDeepLinkOrShare(intent: Intent): ParsedExternalIntent? {
        val accountEmail = sanitizeHeaderField(intent.getStringExtra("accountEmail"))
        val threadId = sanitizeHeaderField(intent.getStringExtra("threadId"))
        val wearOpenId = intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID)
        return when {
            accountEmail.isNotEmpty() && threadId.isNotEmpty() ->
                ParsedExternalIntent.OpenThread(accountEmail, threadId)
            !wearOpenId.isNullOrBlank() ->
                parseWearOpenId(wearOpenId)?.let { ParsedExternalIntent.WearOpen(it) }
            intent.getBooleanExtra("compose", false) ->
                ParsedExternalIntent.OpenComposer
            intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SENDTO ->
                parseShare(intent)
            else -> null
        }
    }

    /** Validate an incoming Microsoft OAuth callback URI (`com.vayunmathur.email://oauth`). */
    fun parseOAuthRedirect(intent: Intent?): Uri? {
        val raw = intent?.data ?: return null
        if (raw.toString().length > MAX_URI_CHARS) return null
        val schemeOk = raw.scheme.equals(OAUTH_SCHEME, ignoreCase = true)
        val hostOk = raw.host.equals(OAUTH_HOST, ignoreCase = true)
        if (!schemeOk || !hostOk) {
            Log.status(TAG, "Rejected OAuth redirect scheme=${raw.scheme} host=${raw.host}")
            return null
        }
        return raw
    }

    /** True only for the allowlisted boot/package-update broadcast actions. */
    fun isValidBootAction(action: String?): Boolean =
        action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == ACTION_QUICKBOOT_POWERON

    /** Trim, strip control characters, and cap an assistant search query. */
    fun sanitizeSearchQuery(raw: String): String = raw.replace(CONTROL_CHARS, " ").trim().take(MAX_SEARCH_QUERY_CHARS)

    /** True when [url] is a well-formed `https://` (or `http://` if permitted) URL with a host. */
    fun isSafeHttpUrl(
        url: String,
        requireHttps: Boolean = false,
        allowLoopbackHttp: Boolean = false,
    ): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_URI_CHARS) return false
        if (HEADER_UNSAFE_CHARS.containsMatchIn(trimmed)) return false
        val parsed = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase() ?: return false
        val host = parsed.host?.takeIf { it.isNotBlank() } ?: return false
        return when (scheme) {
            "https" -> true
            "http" -> !requireHttps || (allowLoopbackHttp && host in LOOPBACK_HOSTS)
            else -> false
        }
    }

    private fun parseShare(intent: Intent): ParsedExternalIntent {
        val mailTo = extractMailTo(intent)
        val rawTo =
            mailTo?.to ?: if (intent.action == Intent.ACTION_SENDTO) {
                intent.data?.schemeSpecificPart?.substringBefore('?') ?: ""
            } else {
                ""
            }
        val to = sanitizeHeaderField(rawTo)
        val cc = sanitizeHeaderField(mailTo?.cc)
        val subject =
            sanitizeHeaderField(
                intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() } ?: mailTo?.subject,
            )
        val body =
            sanitizeBody(
                intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() } ?: mailTo?.body,
            )
        return if (listOf(to, cc, subject, body).all { it.isEmpty() }) {
            ParsedExternalIntent.OpenComposer
        } else {
            ParsedExternalIntent.ShareCompose(to = to, cc = cc, subject = subject, body = body)
        }
    }

    private fun extractMailTo(intent: Intent): MailTo? {
        if (intent.action != Intent.ACTION_SENDTO) return null
        val uriString = intent.data?.toString() ?: return null
        if (!MailTo.isMailTo(uriString)) return null
        return runCatching { MailTo.parse(uriString) }.getOrNull()
    }

    private fun sanitizeHeaderField(value: String?): String =
        value
            .orEmpty()
            .replace(HEADER_UNSAFE_CHARS, " ")
            .trim()
            .take(MAX_HEADER_CHARS)

    private fun sanitizeBody(value: String?): String = value.orEmpty().replace("\u0000", "").take(MAX_BODY_CHARS)

    private fun isAllowedExternalEmlUri(
        context: Context,
        uri: Uri,
    ): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        return when (scheme) {
            "content" -> !uri.authority.equals("${context.packageName}.fileprovider", ignoreCase = true)
            "file" -> {
                val path = uri.path
                !path.isNullOrBlank() && !isInsidePrivateAppStorage(context, path)
            }
            else -> false
        }
    }

    private fun isInsidePrivateAppStorage(
        context: Context,
        path: String,
    ): Boolean {
        val target =
            try {
                File(path).canonicalPath
            } catch (e: IOException) {
                Log.debug(TAG, "Cannot canonicalize EML file path: ${e.message}")
                return true
            } catch (e: SecurityException) {
                Log.debug(TAG, "Cannot canonicalize EML file path: ${e.message}")
                return true
            }
        val privateRoots =
            listOfNotNull(
                context.dataDir,
                context.filesDir,
                context.cacheDir,
                context.noBackupFilesDir,
            ).mapNotNull { dir ->
                runCatching { dir.canonicalPath }.getOrNull()
            }
        return privateRoots.any { root ->
            target == root || target.startsWith("$root${File.separator}")
        }
    }

    private fun looksLikeEml(
        context: Context,
        intent: Intent,
        dataUri: Uri,
    ): Boolean {
        val lowerMime = intent.type?.lowercase() ?: ""
        if (lowerMime.contains("rfc822") || lowerMime.contains("mbox")) return true
        val lastSeg = dataUri.lastPathSegment ?: ""
        if (lastSeg.endsWith(".eml", ignoreCase = true)) return true
        if (dataUri.scheme != "content") return false
        return queryDisplayName(context, dataUri)?.endsWith(".eml", ignoreCase = true) == true
    }

    private fun queryDisplayName(
        context: Context,
        dataUri: Uri,
    ): String? =
        try {
            context
                .contentResolver
                .query(
                    dataUri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
        } catch (e: SecurityException) {
            Log.debug(TAG, "Could not query display name for $dataUri: ${e.message}")
            null
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG, "Could not query display name for $dataUri: ${e.message}")
            null
        }
}
