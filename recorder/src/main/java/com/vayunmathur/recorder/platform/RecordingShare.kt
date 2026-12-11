package com.vayunmathur.recorder.platform

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.vayunmathur.library.log.Log
import com.vayunmathur.recorder.data.Recording
import java.io.File

private const val TAG = "RecordingShare"

/**
 * Builds the audio-only share intent for a recording: `ACTION_SEND` with a
 * FileProvider URI (never a raw `file://` URI, never the private transcript)
 * and a one-shot read grant. Returns null when [file] does not exist or
 * falls outside the configured `recordings/` provider path.
 */
fun shareRecordingIntent(
    context: Context,
    recording: Recording,
    file: File,
): Intent? {
    if (!file.isFile) {
        Log.status(TAG, "Cannot share missing audio file for recording id=${recording.id}")
        return null
    }
    val uri =
        try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (expected: IllegalArgumentException) {
            Log.error(TAG, "FileProvider rejected recording file for id=${recording.id}", expected)
            return null
        }
    return Intent(Intent.ACTION_SEND).apply {
        type = "audio/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, recording.title)
        clipData = ClipData.newRawUri(recording.title, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
