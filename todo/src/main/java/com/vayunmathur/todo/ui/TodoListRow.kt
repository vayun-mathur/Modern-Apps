package com.vayunmathur.todo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.vayunmathur.library.ui.Haptics
import com.vayunmathur.library.ui.IconDragHandle
import com.vayunmathur.library.ui.ReorderableItem
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.animatedDp
import com.vayunmathur.library.ui.itemMotion
import com.vayunmathur.library.ui.reorderDragHandle
import com.vayunmathur.todo.R
import com.vayunmathur.todo.domain.TodoRow

/** Per-row behaviour the list screen supplies. */
class TodoListRowHandlers(
    val onToggle: (TodoRow) -> Unit,
    val onDelete: (TodoRow) -> Unit,
    val onClick: (TodoRow) -> Unit,
    val onLongClick: (TodoRow) -> Unit,
    /** Null when the row cannot move in that direction. */
    val onMoveUp: ((TodoRow) -> Unit)?,
    val onMoveDown: ((TodoRow) -> Unit)?,
)

/** A row as placed in the lazy list: swipe actions, drag-to-reorder and accessibility actions. */
@Composable
fun LazyItemScope.TodoListRow(
    row: TodoRow,
    display: TodoRowDisplay,
    reorder: TodoReorderState?,
    haptics: Haptics,
    handlers: TodoListRowHandlers,
) {
    val id = row.todo.id
    val dragging = reorder?.drag?.draggingKey == id
    val itemModifier = if (dragging) {
        Modifier.zIndex(1f).graphicsLayer { translationY = reorder.drag.draggingItemTranslation }
    } else {
        itemMotion()
    }
    val toggleLabel = stringResource(if (row.todo.done) R.string.action_mark_not_done else R.string.action_mark_done)
    val upLabel = stringResource(R.string.action_move_up)
    val downLabel = stringResource(R.string.action_move_down)
    val deleteLabel = stringResource(R.string.delete)
    val a11y = buildList {
        add(
            CustomAccessibilityAction(toggleLabel) {
                handlers.onToggle(row)
                true
            },
        )
        add(
            CustomAccessibilityAction(deleteLabel) {
                handlers.onDelete(row)
                true
            },
        )
        handlers.onMoveUp?.let { up ->
            add(
                CustomAccessibilityAction(upLabel) {
                    up(row)
                    true
                },
            )
        }
        handlers.onMoveDown?.let { down ->
            add(
                CustomAccessibilityAction(downLabel) {
                    down(row)
                    true
                },
            )
        }
    }
    val callbacks = TodoRowCallbacks(
        onToggle = { handlers.onToggle(row) },
        onClick = { handlers.onClick(row) },
        onLongClick = { handlers.onLongClick(row) },
        accessibilityActions = a11y,
    )
    val content: @Composable (Boolean) -> Unit = { isDragging ->
        val elevation = animatedDp(if (isDragging) ROW_DRAG_ELEVATION else 0.dp)
        TodoSwipeRow(
            enabled = !display.selectionMode && !isDragging,
            onComplete = { handlers.onToggle(row) },
            onDelete = { handlers.onDelete(row) },
        ) {
            Surface(shadowElevation = elevation) {
                TodoRowItem(
                    row = row,
                    query = display.query,
                    now = display.now,
                    showList = display.showList,
                    selected = display.selected,
                    elevation = elevation,
                    callbacks = callbacks,
                    grocery = display.grocery,
                    selectionMode = display.selectionMode,
                    active = display.active,
                    trailing = if (reorder != null && !display.selectionMode) {
                        { DragHandle(reorder, id, haptics) }
                    } else {
                        null
                    },
                )
            }
        }
    }
    if (reorder != null) {
        ReorderableItem(reorder.drag, key = id, modifier = itemModifier, content = content)
    } else {
        Box(itemModifier) { content(false) }
    }
}

/** How a row is drawn in the current screen state. */
data class TodoRowDisplay(
    val query: String,
    val now: Long,
    val showList: Boolean,
    val selected: Boolean,
    val selectionMode: Boolean,
    /** True in the Grocery view: strip quantities from titles and chip them in the meta line. */
    val grocery: Boolean = false,
    /** True when this task is currently open in the two-pane detail view. */
    val active: Boolean = false,
)

@Composable
private fun DragHandle(reorder: TodoReorderState, key: Long, haptics: Haptics) {
    val dragLabel = stringResource(R.string.action_drag_reorder)
    // Not a button: the reorder modifier owns the drag gesture, so the grip
    // is a plain container rather than a tappable IconButton with no click.
    Box(
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = dragLabel }
            .reorderDragHandle(
                reorderState = reorder.drag,
                key = key,
                onDragStarted = { haptics.longPress() },
                onDragStopped = { haptics.confirm() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        IconDragHandle()
    }
}
