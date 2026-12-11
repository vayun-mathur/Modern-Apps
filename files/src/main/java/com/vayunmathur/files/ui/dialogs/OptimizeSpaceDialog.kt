package com.vayunmathur.files.ui.dialogs

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vayunmathur.files.R
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

/**
 * "Optimize space" confirmation for `Route.OptimizeSpaceDialog`, stateless:
 * the count, media kind and total size travel in the route. Confirming
 * reports the choice; the originals are then deleted and replaced by the
 * worker, so the copy warns that this cannot be undone.
 */
@Composable
fun OptimizeSpaceDialog(
    count: Int,
    kind: String,
    totalBytes: Long,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val pluralsRes =
        when (kind) {
            "IMAGES" -> R.plurals.optimize_images_message
            "AUDIO" -> R.plurals.optimize_audio_message
            else -> R.plurals.optimize_videos_message
        }
    val message =
        pluralStringResource(
            pluralsRes,
            count,
            count,
            Formatter.formatShortFileSize(context, totalBytes),
        )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.optimize_space)) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.optimize)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
        },
    )
}
