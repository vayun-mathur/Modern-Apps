package com.vayunmathur.todo.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconCheckCircle
import com.vayunmathur.library.ui.IconEvent
import com.vayunmathur.library.ui.IconFire
import com.vayunmathur.library.ui.IconFlag
import com.vayunmathur.library.ui.IconInbox
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconLocalOffer
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.IconShoppingCart
import com.vayunmathur.library.ui.IconToday
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.NavigationDrawerItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.todo.domain.TodoView

/** Everything the view drawer draws. */
data class DrawerUiState(
    val view: TodoView = TodoView.Inbox,
    val counts: Map<TodoView, Int> = emptyMap(),
    val lists: List<TodoList> = emptyList(),
    val tags: List<String> = emptyList(),
    /** e.g. "Synced 5 min ago", or null when sync was never set up. */
    val syncStatus: String? = null,
)

/** Callbacks for the view drawer; no-op defaults let previews render without behaviour. */
interface DrawerActions {
    fun select(view: TodoView) {}
    fun newList() {}
    fun editList(list: TodoList) {}
    fun openSettings() {}
}

/** Smart views, lists (long-press to edit), tags, and settings. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ViewDrawerContent(state: DrawerUiState, actions: DrawerActions, modifier: Modifier = Modifier) {
    val editListLabel = stringResource(R.string.edit_list)
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 16.dp)) {
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
        )
        TodoView.smartViews.forEach { view ->
            val count = state.counts[view]
            val title = ViewTitle.resId(view)?.let { stringResource(it) } ?: viewTitle(view, state.lists)
            NavigationDrawerItem(
                label = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                selected = state.view == view,
                onClick = { actions.select(view) },
                icon = { SmartViewIcon(view) },
                badge = count?.takeIf { it > 0 }?.let { { Text(it.toString()) } },
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SectionLabel(stringResource(R.string.lists))
        state.lists.forEach { list ->
            val view = TodoView.InList(list.syncId)
            val isSelected = state.view == view
            val tint = list.color?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
            val count = state.counts[view]?.takeIf { it > 0 }
            val containerColor =
                if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
            val contentColor =
                if (isSelected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            // Custom pill row instead of NavigationDrawerItem so its inner Surface(onClick) does
            // not swallow touch long-presses or block the "Edit list" accessibility custom action.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(CircleShape)
                    .background(containerColor)
                    .combinedClickable(
                        onClick = { actions.select(view) },
                        onLongClick = { actions.editList(list) },
                        onLongClickLabel = editListLabel,
                    )
                    .semantics(mergeDescendants = true) {
                        selected = isSelected
                        customActions = listOf(
                            CustomAccessibilityAction(editListLabel) {
                                actions.editList(list)
                                true
                            },
                        )
                    }
                    .padding(start = 16.dp, end = 24.dp),
            ) {
                ListIcon(list.icon, tint = tint)
                Spacer(Modifier.width(12.dp))
                Text(
                    list.name,
                    color = contentColor,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (count != null) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        count.toString(),
                        color = contentColor,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.new_list), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            selected = false,
            onClick = actions::newList,
            icon = { IconAdd() },
        )
        if (state.tags.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionLabel(stringResource(R.string.tags))
            state.tags.forEach { tag ->
                val view = TodoView.Tagged(tag)
                NavigationDrawerItem(
                    label = { Text(tag, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    selected = state.view == view,
                    onClick = { actions.select(view) },
                    icon = { IconLocalOffer() },
                )
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.settings), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            selected = false,
            onClick = actions::openSettings,
            icon = { IconSettings() },
        )
        state.syncStatus?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
    )
}

@Composable
private fun SmartViewIcon(view: TodoView) = when (view) {
    TodoView.Inbox -> IconInbox()
    TodoView.Today -> IconToday()
    TodoView.Upcoming -> IconEvent()
    TodoView.Priority -> IconFlag()
    TodoView.All -> IconList()
    TodoView.Completed -> IconCheckCircle()
    TodoView.Habits -> IconFire()
    TodoView.Grocery -> IconShoppingCart()
    else -> Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
}
