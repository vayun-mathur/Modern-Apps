package com.vayunmathur.flashcards.ui

import android.content.Context
import android.net.Uri
import com.vayunmathur.library.log.Log
import java.io.IOException

private const val TAG = "NoteListFileHelpers"

internal fun queryFileName(context: Context, uri: Uri): String? =
    try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    } catch (e: SecurityException) {
        Log.error(TAG, "Permission denied querying display name for $uri", e)
        null
    } catch (e: IllegalArgumentException) {
        Log.error(TAG, "Invalid URI querying display name for $uri", e)
        null
    }

internal fun isZip(context: Context, uri: Uri): Boolean =
    try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val header = ByteArray(2)
            input.read(header) == 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()
        } ?: false
    } catch (e: IOException) {
        Log.error(TAG, "Failed reading header for $uri", e)
        false
    } catch (e: SecurityException) {
        Log.error(TAG, "Permission denied reading header for $uri", e)
        false
    }
