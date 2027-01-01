package com.vayunmathur.notes.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.LocalContentColor
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OdfMarkdownEditorController
import com.vayunmathur.library.ui.OdfMarkdownEditorField
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.ui.rememberOdfMarkdownEditorController
import com.vayunmathur.library.util.SharedEditableText
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.NoteBlock
import com.vayunmathur.notes.platform.NoteActions
import com.vayunmathur.notes.platform.NoteImageStore
import com.vayunmathur.notes.platform.NoteUiState

/**
 * Shared scrolling note editor body used by both [com.vayunmathur.notes.ui.NoteScreen]
 * and [com.vayunmathur.notes.ui.JournalScreen]: editable title, tag editor, ordered
 * text/image/ink blocks, and tap-below whitespace to focus the last text block.
 */
@Composable
fun NoteEditorBody(
    state: NoteUiState,
    actions: NoteActions,
    modifier: Modifier = Modifier,
    sharedTextKey: Any? = null,
    onFocusChange: (String?, OdfMarkdownEditorController?) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val textControllers = remember { mutableStateMapOf<String, OdfMarkdownEditorController>() }
    val tapBelowInteraction = remember { MutableInteractionSource() }

    fun focusNoteStart() {
        val firstTextId = state.blocks.firstOrNull { it is NoteBlock.Text }?.id ?: return
        textControllers[firstTextId]?.requestFocusAtEnd()
    }

    fun focusNoteEnd() {
        val lastTextId = state.blocks.lastOrNull { it is NoteBlock.Text }?.id ?: return
        textControllers[lastTextId]?.requestFocusAtEnd()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .widthIn(max = DesktopContentMaxWidth)
                    .fillMaxWidth(),
        ) {
            val minContentHeight = maxHeight
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = paneContentMargin())
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = minContentHeight),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                BasicTextField(
                    value = state.title,
                    onValueChange = { actions.setTitle(it) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).semantics { heading() },
                    singleLine = true,
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Next,
                        ),
                    keyboardActions = KeyboardActions(onNext = { focusNoteStart() }),
                    textStyle = MaterialTheme.typography.headlineMedium.copy(color = LocalContentColor.current),
                    cursorBrush = SolidColor(LocalContentColor.current),
                    decorationBox = { innerTextField ->
                        Box {
                            if (state.title.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.title),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style =
                                        MaterialTheme.typography.headlineMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        ),
                                )
                            }
                            SharedEditableText(
                                key = sharedTextKey,
                                value = state.title,
                                style = MaterialTheme.typography.headlineMedium,
                            ) { innerTextField() }
                        }
                    },
                )

                NoteTagEditor(
                    tags = state.tags,
                    knownTags = state.knownTags,
                    onAdd = { actions.addTag(it) },
                    onRemove = { actions.removeTag(it) },
                    modifier = Modifier.padding(vertical = 4.dp),
                )

                state.blocks.forEach { block ->
                    key(block.id) {
                        when (block) {
                            is NoteBlock.Text -> {
                                val controller =
                                    rememberOdfMarkdownEditorController(
                                        initialMarkdown = block.markdown,
                                    ) { newMd ->
                                        actions.setBlockMarkdown(block.id, newMd)
                                    }
                                LaunchedEffect(controller.focused) {
                                    if (controller.focused) {
                                        onFocusChange(block.id, controller)
                                    }
                                }
                                DisposableEffect(controller) {
                                    textControllers[block.id] = controller
                                    onDispose {
                                        textControllers.remove(block.id)
                                        onFocusChange(null, null)
                                    }
                                }
                                OdfMarkdownEditorField(
                                    controller = controller,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            is NoteBlock.Image -> {
                                val imageFile =
                                    remember(context, block.fileName) {
                                        NoteImageStore.fileFor(context, block.fileName)
                                    }
                                ImageBlock(
                                    block = block,
                                    file = imageFile,
                                    onResize = { fraction -> actions.resizeImage(block.id, fraction) },
                                    onMoveUp = { actions.moveBlock(block.id, -1) },
                                    onMoveDown = { actions.moveBlock(block.id, 1) },
                                    onDelete = { actions.deleteBlock(block.id) },
                                )
                            }

                            is NoteBlock.Ink ->
                                InkBlock(
                                    block = block,
                                    onEdit = { actions.editDrawing(block) },
                                    onMoveUp = { actions.moveBlock(block.id, -1) },
                                    onMoveDown = { actions.moveBlock(block.id, 1) },
                                    onDelete = { actions.deleteBlock(block.id) },
                                )
                        }
                    }
                }

                // Empty space below the last block: let a tap anywhere under it drop the caret at the end.
                val editBodyLabel = stringResource(R.string.edit_note_body)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clickable(
                            interactionSource = tapBelowInteraction,
                            indication = null,
                            onClickLabel = editBodyLabel,
                        ) { focusNoteEnd() },
                )
            }
        }
    }
}
