package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconCode
import com.vayunmathur.library.ui.IconDescription
import com.vayunmathur.library.ui.IconFile
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.madeveloper.domain.DevPresentation
import com.vayunmathur.madeveloper.domain.FileKind
import com.vayunmathur.madeveloper.domain.TreeEntry

/** One file or directory row inside a repository tree listing. */
@Composable
fun TreeEntryRow(
    entry: TreeEntry,
    onClick: () -> Unit,
) {
    val kind = DevPresentation.fileKindFor(entry.name, entry.isDir)
    ListItem(
        headlineContent = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                when {
                    entry.isDir -> "Folder"
                    entry.size != null -> "${entry.size} B"
                    else -> "File"
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            val iconModifier = Modifier.clearAndSetSemantics {}
            when (kind) {
                FileKind.Folder -> IconFolder(iconModifier)
                FileKind.Code -> IconCode(iconModifier)
                FileKind.Markup, FileKind.Text -> IconDescription(iconModifier)
                FileKind.Image -> IconImage(iconModifier)
                FileKind.Archive, FileKind.Data -> IconFile(iconModifier)
                FileKind.Other -> IconFile(iconModifier)
            }
        },
        trailingContent = { IconChevronRight(Modifier.clearAndSetSemantics {}) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}
