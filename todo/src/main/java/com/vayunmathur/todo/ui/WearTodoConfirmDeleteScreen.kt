package com.vayunmathur.todo.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.wearlink.WearDeleteButton
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.WearTodoStore

/** Delete needs an explicit confirmation on the watch (no swipe-to-delete). */
@Composable
fun WearTodoConfirmDeleteScreen(
    store: WearTodoStore,
    syncId: String,
    pageKey: String = "",
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    WearTodoConfirmDeleteContent(
        onConfirm = {
            store.delete(syncId, pageKey)
            onDone()
        },
        onCancel = onCancel,
    )
}

/** Stateless confirmation behind [WearTodoConfirmDeleteScreen]: actions are parameters for previews. */
@Composable
internal fun WearTodoConfirmDeleteContent(onConfirm: () -> Unit, onCancel: () -> Unit) {
    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item {
            Text(
                stringResource(R.string.wear_delete_confirm),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { heading() },
            )
        }
        item {
            Chip(
                onClick = onCancel,
                label = { Text(stringResource(R.string.wear_cancel), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
        item {
            WearDeleteButton(
                label = stringResource(R.string.wear_delete),
                onClick = onConfirm,
                icon = { IconDelete(tint = LocalContentColor.current) },
            )
        }
    }
}
