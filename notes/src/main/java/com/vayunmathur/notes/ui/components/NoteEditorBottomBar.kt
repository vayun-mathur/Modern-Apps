package com.vayunmathur.notes.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.EditorBottomBar
import com.vayunmathur.library.ui.FormatIconButton
import com.vayunmathur.library.ui.IconDraw
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.OdfMarkdownEditorController
import com.vayunmathur.library.ui.OdfMarkdownEditorToolbar
import com.vayunmathur.notes.R

/**
 * Shared editor bottom bar used by both regular notes and daily journal entries:
 * shows the markdown formatting toolbar while a text block is focused, followed
 * by the insert image and insert drawing actions.
 */
@Composable
fun NoteEditorBottomBar(
    activeController: OdfMarkdownEditorController?,
    focusedBlockId: String?,
    onAddImage: (String?) -> Unit,
    onAddDrawing: (String?) -> Unit,
) {
    val insertButtons: @Composable RowScope.() -> Unit = {
        FormatIconButton(
            contentDescription = stringResource(R.string.add_image),
            onClick = { onAddImage(focusedBlockId) },
        ) { IconImage() }
        FormatIconButton(
            contentDescription = stringResource(R.string.add_drawing),
            onClick = { onAddDrawing(focusedBlockId) },
        ) { IconDraw() }
    }
    if (activeController != null && activeController.focused) {
        OdfMarkdownEditorToolbar(activeController, trailing = insertButtons)
    } else {
        EditorBottomBar(scrollable = true, content = insertButtons)
    }
}
