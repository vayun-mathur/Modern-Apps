package com.vayunmathur.notes.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.platform.NotesViewModel
import com.vayunmathur.notes.platform.exportNoteMarkdown
import com.vayunmathur.notes.platform.markdownCacheUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "NoteShareHelper"
private const val INLINE_SHARE_CHAR_LIMIT = 100_000

/** Launches the Android share chooser for a prepared [NotesViewModel.NoteShare]. */
internal fun launchNoteShareIntent(
    context: Context,
    share: NotesViewModel.NoteShare,
    shareNoteLabel: String,
) {
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_STREAM, share.uri)
            // Only inline the markdown as text when it is small. Notes with images
            // embed base64 data URIs, which can be many MB and would overflow the
            // Binder transaction limit (TransactionTooLargeException). In that case
            // the .md file (EXTRA_STREAM) is the payload.
            if (share.markdown.length < INLINE_SHARE_CHAR_LIMIT) {
                putExtra(Intent.EXTRA_TEXT, share.markdown)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    ExternalIntents.launch(context, Intent.createChooser(intent, shareNoteLabel))
}

/**
 * Exports [note] to Markdown and writes it to [clipboard], falling back to a cached
 * FileProvider URI when the exported content exceeds Binder's inline limit. Returns
 * false on failure so callers can show a localized error message.
 */
@Suppress("TooGenericExceptionCaught")
internal suspend fun copyNoteToClipboard(
    context: Context,
    clipboard: Clipboard,
    note: Note,
    clipLabel: String,
): Boolean =
    try {
        val clip =
            withContext(Dispatchers.IO) {
                val markdown = exportNoteMarkdown(context, note)
                if (markdown.length < INLINE_SHARE_CHAR_LIMIT) {
                    ClipData.newPlainText(clipLabel, markdown)
                } else {
                    val uri = markdownCacheUri(context, note, markdown)
                    ClipData.newUri(context.contentResolver, clipLabel, uri)
                }
            }
        clipboard.setClipEntry(ClipEntry(clip))
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.error(TAG, "Error copying note to clipboard", e)
        false
    }
