package com.vayunmathur.files.ui.dialogs

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.files.R
import com.vayunmathur.files.platform.FileBrowserItem
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * File details (name, path, type, size, modification date, folder contents). Rendered when
 * the user picks Properties from a file's menu; dismissed with [onDismiss].
 */
@Composable
fun PropertiesDialog(
    item: FileBrowserItem,
    onDismiss: () -> Unit,
    initialContentsCount: Int? = null,
) {
    val context = LocalContext.current
    val baseDetails = remember(item) { buildBaseDetails(context, item) }
    val contentsCount by produceState<Int?>(initialValue = initialContentsCount, key1 = item.key) {
        if (initialContentsCount != null) {
            value = initialContentsCount
            return@produceState
        }
        val dir = item.realFile
        value =
            if (dir != null && item.isDirectory) {
                withContext(Dispatchers.IO) { countContents(dir) }
            } else {
                null
            }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                baseDetails.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                PropertyRow(stringResource(R.string.prop_path), baseDetails.path)
                PropertyRow(stringResource(R.string.sort_type), baseDetails.typeLabel)
                baseDetails.sizeLabel?.let { size ->
                    PropertyRow(stringResource(R.string.sort_size), size)
                }
                PropertyRow(stringResource(R.string.prop_modified), baseDetails.modifiedLabel)
                contentsCount?.let { contents ->
                    PropertyRow(stringResource(R.string.prop_items), contents.toString())
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

/** One label/value row inside the properties dialog. */
@Composable
private fun PropertyRow(
    label: String,
    value: String,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline,
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Everything [PropertiesDialog] draws, precomputed without blocking main-thread disk I/O. */
private data class FileDetails(
    val title: String,
    val path: String,
    val typeLabel: String,
    val sizeLabel: String?,
    val modifiedLabel: String,
)

private fun buildBaseDetails(
    context: Context,
    item: FileBrowserItem,
): FileDetails {
    val typeLabel =
        if (item.isDirectory) {
            context.getString(R.string.type_folder)
        } else {
            context.getString(R.string.type_file)
        }
    val file = item.realFile
    return FileDetails(
        title = file?.name ?: item.name,
        path = file?.absolutePath ?: item.zipInnerPath ?: item.name,
        typeLabel = typeLabel,
        sizeLabel =
            if (!item.isDirectory) {
                item.size?.let { Formatter.formatShortFileSize(context, it) }
            } else {
                null
            },
        modifiedLabel = formatDate(item.lastModified),
    )
}

private fun formatDate(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

private fun countContents(dir: File): Int? = runCatching { dir.listFiles()?.size }.getOrNull()
