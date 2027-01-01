package com.vayunmathur.notes.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.OdfMarkdownEditorController
import com.vayunmathur.notes.platform.NoteActions
import com.vayunmathur.notes.platform.NoteUiState
import com.vayunmathur.notes.ui.components.NoteEditorBody
import com.vayunmathur.notes.ui.components.NoteEditorBottomBar

/**
 * The note editor, with no dependency on the ViewModel or the back stack so it can be
 * rendered from a `@Preview` — see `src/screenshotTest`, which is where the store listing
 * images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteScreen(
    state: NoteUiState,
    actions: NoteActions,
    sharedTextKey: Any? = null,
) {
    // Which text block currently has focus, so new media is inserted next to it
    // and the formatting toolbar targets the right editor.
    var focusedBlockId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeController by remember { mutableStateOf<OdfMarkdownEditorController?>(null) }

    AppScaffold(
        title = {},
        onNavigateBack = { actions.back() },
        actions = {
            IconButton({ actions.copyNote() }) { IconCopy() }
            IconButton({ actions.shareNote() }) { IconShare() }
            IconButton({ actions.deleteNote() }) { IconDelete() }
        },
        bottomBar = {
            NoteEditorBottomBar(
                activeController = activeController,
                focusedBlockId = focusedBlockId,
                onAddImage = actions::addImage,
                onAddDrawing = actions::addDrawing,
            )
        },
    ) { pad ->
        NoteEditorBody(
            state = state,
            actions = actions,
            modifier = Modifier.padding(pad),
            sharedTextKey = sharedTextKey,
            onFocusChange = { blockId, controller ->
                focusedBlockId = blockId
                activeController = controller
            },
        )
    }
}
