package com.vayunmathur.recorder.platform

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.vayunmathur.recorder.data.Recording
import java.io.File

/**
 * Builds the share intent for a recording's audio file: `ACTION_SEND`
 * with a FileProvider URI (never a raw `file://` URI) and a one-shot
 * read grant, following the notes/files sharing pattern.
 */
fun shareRecordingIntent(
    context: Context,
    recording: Recording,
    file: File,
): Intent {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    return Intent(Intent.ACTION_SEND).apply {
        type = "audio/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, recording.title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
