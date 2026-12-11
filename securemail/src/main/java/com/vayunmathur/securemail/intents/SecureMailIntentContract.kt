package com.vayunmathur.securemail.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.securemail.Route
import com.vayunmathur.securemail.domain.mail.AddressValidator
import java.io.File
import java.io.IOException

/**
 * Validated IPC contract for every exported entry point in `:securemail`:
 * `MainActivity` (`SEND` `text/plain`, `SENDTO` `mailto:`, watch open-on-phone)
 * and `BootReceiver` broadcast actions.
 *
 * Strips CR/LF/NUL characters from all mail header fields (`to`, `cc`, `bcc`,
 * `subject`) to prevent header injection, caps field sizes to stay well under
 * Binder/SavedState limits, and provides a safe external-URI check that rejects
 * app-private `file://` paths and this app's own `FileProvider` authority.
 */
internal object SecureMailIntentContract {
    private const val TAG = "SecureMailIntentContract"
    private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    private const val MAX_ENTITY_ID_CHARS = 128
    private const val MAX_HEADER_CHARS = 2_000
    private const val MAX_BODY_CHARS = 250_000

    private val HEADER_UNSAFE_CHARS = Regex("[\\r\\n\\u0000]")

    /** True only for the allowlisted boot/package-update broadcast actions. */
    fun isValidBootAction(action: String?): Boolean =
        action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == ACTION_QUICKBOOT_POWERON

    /** Parses and sanitizes an incoming [MainActivity] intent into a [Route], or null if ignored. */
    fun parseMainIntent(intent: Intent?): Route? {
        if (intent == null) return null
        val rawWearOpenId = intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID)?.trim()
        if (!rawWearOpenId.isNullOrEmpty()) {
            return if (isValidEntityId(rawWearOpenId)) {
                Route.Reader(rawWearOpenId)
            } else {
                Log.status(TAG, "Rejected invalid watch open-on-phone entity id")
                null
            }
        }
        return when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SENDTO -> parseComposeIntent(intent)
            else -> null
        }
    }

    /**
     * True when [uri] is a permitted external URI (`content://` outside this app's
     * own `FileProvider`, or `file://` outside this app's private data directories).
     */
    fun isSafeExternalUri(
        context: Context,
        uri: Uri,
    ): Boolean =
        when (uri.scheme?.lowercase()) {
            "content" -> {
                val authority = uri.authority
                !authority.isNullOrBlank() &&
                    !authority.equals("${context.packageName}.fileprovider", ignoreCase = true)
            }
            "file" -> {
                val path = uri.path
                !path.isNullOrBlank() && !isInsidePrivateAppStorage(context, path)
            }
            else -> false
        }

    internal fun sanitizeHeaderField(value: String?): String =
        value
            .orEmpty()
            .replace(HEADER_UNSAFE_CHARS, " ")
            .trim()
            .take(MAX_HEADER_CHARS)

    internal fun sanitizeBody(value: String?): String =
        value
            .orEmpty()
            .replace("\u0000", "")
            .take(MAX_BODY_CHARS)

    internal fun isValidEntityId(entityId: String): Boolean =
        entityId.isNotBlank() &&
            entityId.length <= MAX_ENTITY_ID_CHARS &&
            entityId.none { it.isISOControl() }

    private fun parseComposeIntent(intent: Intent): Route.Composer? {
        val data = intent.data
        val isSendTo = intent.action == Intent.ACTION_SENDTO
        if (isSendTo && data != null && !data.scheme.equals("mailto", ignoreCase = true)) {
            Log.status(TAG, "Rejected SENDTO intent with unsupported scheme=${data.scheme}")
            return null
        }
        val mailto =
            if (isSendTo && data != null) {
                AddressValidator.parseMailto(data.toString())
            } else {
                AddressValidator.MailtoParts()
            }
        val extraTo = sanitizeRecipientExtras(intent.getStringArrayExtra(Intent.EXTRA_EMAIL))
        val extraCc = sanitizeRecipientExtras(intent.getStringArrayExtra(Intent.EXTRA_CC))
        val extraBcc = sanitizeRecipientExtras(intent.getStringArrayExtra(Intent.EXTRA_BCC))
        val to = mergeRecipientLists(mailto.to, extraTo)
        val cc = mergeRecipientLists(mailto.cc, extraCc)
        val bcc = mergeRecipientLists(mailto.bcc, extraBcc)
        val rawSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() } ?: mailto.subject
        val rawBody = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() } ?: mailto.body
        return Route.Composer(
            to = to,
            cc = cc,
            bcc = bcc,
            subject = sanitizeHeaderField(rawSubject),
            body = sanitizeBody(rawBody),
        )
    }

    private fun sanitizeRecipientExtras(raw: Array<String>?): String =
        raw
            ?.map { sanitizeHeaderField(it) }
            ?.filter { it.isNotEmpty() }
            ?.joinToString(", ")
            .orEmpty()

    private fun mergeRecipientLists(
        first: String,
        second: String,
    ): String =
        listOf(sanitizeHeaderField(first), sanitizeHeaderField(second))
            .filter { it.isNotBlank() }
            .joinToString(", ")
            .take(MAX_HEADER_CHARS)

    private fun isInsidePrivateAppStorage(
        context: Context,
        path: String,
    ): Boolean {
        val target =
            try {
                File(path).canonicalPath
            } catch (e: IOException) {
                Log.status(TAG, "Cannot canonicalize file URI path", e)
                return true
            } catch (e: SecurityException) {
                Log.status(TAG, "Security denial canonicalizing file URI path", e)
                return true
            }
        val appContext = context.applicationContext
        val privateRoots =
            listOfNotNull(
                appContext.dataDir,
                appContext.filesDir,
                appContext.cacheDir,
                appContext.noBackupFilesDir,
                appContext.codeCacheDir,
            ).mapNotNull { dir ->
                try {
                    dir.canonicalPath
                } catch (_: IOException) {
                    null
                }
            }
        return privateRoots.any { root ->
            target == root || target.startsWith("$root${File.separator}")
        }
    }
}
