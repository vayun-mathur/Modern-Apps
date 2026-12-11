package com.vayunmathur.library.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import com.vayunmathur.library.log.Log

/** Extracts shared file URIs and display names from incoming intents. */
object IntentHelper {
    private const val TAG = "IntentHelper"

    /**
     * Extracts file URIs from an intent (ACTION_VIEW or ACTION_SEND).
     */
    fun getUrisFromIntent(intent: Intent): List<Uri> {
        val uris = mutableListOf<Uri>()
        try {
            when (intent.action) {
                Intent.ACTION_VIEW -> {
                    intent.data?.let { uris.add(it) }
                }
                Intent.ACTION_SEND -> {
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris.add(it) }
                }
                Intent.ACTION_SEND_MULTIPLE -> {
                    IntentCompat.getParcelableArrayListExtra(
                        intent,
                        Intent.EXTRA_STREAM,
                        Uri::class.java
                    )?.let { uris.addAll(it) }
                }
            }
        } catch (expected: BadParcelableException) {
            Log.status(TAG, "Ignoring unreadable parcelable extra in ${intent.action}", expected)
        }
        return uris
    }

    /**
     * Resolves the display name for a given URI.
     */
    fun getFileName(context: Context, uri: Uri): String? {
        var result: String? = if (uri.scheme == "content") queryDisplayName(context, uri) else null
        if (result == null) {
            result = uri.path
            val cut = result?.lastIndexOf('/') ?: -1
            if (cut != -1) {
                result = result?.substring(cut + 1)
            }
        }
        return result
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val index = if (c.moveToFirst()) c.getColumnIndex(OpenableColumns.DISPLAY_NAME) else -1
            if (index != -1) c.getString(index) else null
        }
    } catch (expected: SecurityException) {
        Log.status(TAG, "ContentResolver denied display name lookup for $uri", expected)
        null
    } catch (expected: IllegalArgumentException) {
        Log.status(TAG, "ContentResolver rejected display name lookup for $uri", expected)
        null
    }
}
