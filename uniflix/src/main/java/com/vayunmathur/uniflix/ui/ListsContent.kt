package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.UserList
import com.vayunmathur.uniflix.data.UserListItem
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType

/**
 * Stateless user-lists body: create a list, file titles, remove. Split out
 * of [ListsScreen] so screenshot captures render it from literal lists.
 */
@Composable
fun ListsContent(
    lists: List<Pair<UserList, List<UserListItem>>>,
    onBack: (() -> Unit)?,
    onCreateList: (String) -> Unit = {},
    onDeleteList: (UserList) -> Unit = {},
    onRenameList: (UserList, String) -> Unit = { _, _ -> },
    onDeleteItem: (UserListItem) -> Unit = {},
    onOpenDetail: (MediaItem) -> Unit = {},
) {
    var draft by remember { mutableStateOf("") }
    var renamingId by remember { mutableStateOf<Long?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    AppScaffold(
        title = "Lists",
        onNavigateBack = onBack,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        label = { Text("New list") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Button(onClick = {
                        onCreateList(draft)
                        draft = ""
                    }, enabled = draft.isNotBlank()) { Text("Add") }
                }
                if (lists.isEmpty()) {
                    Text(
                        stringResource(R.string.lists_none_yet),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                lists.forEach { (list, items) ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (renamingId == list.id) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = renameDraft,
                                        onValueChange = { renameDraft = it },
                                        label = { Text(stringResource(R.string.list_name)) },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                    )
                                    Button(
                                        onClick = {
                                            onRenameList(list, renameDraft)
                                            renamingId = null
                                        },
                                        enabled = renameDraft.isNotBlank(),
                                    ) { Text(stringResource(R.string.rename)) }
                                    TextButton(onClick = { renamingId = null }) {
                                        Text(stringResource(UiR.string.cancel))
                                    }
                                }
                            } else {
                                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                    Text(list.name, style = MaterialTheme.typography.titleMedium)
                                    Row {
                                        IconButton(onClick = {
                                            renamingId = list.id
                                            renameDraft = list.name
                                        }) { IconEdit() }
                                        IconButton(onClick = { onDeleteList(list) }) { IconDelete() }
                                    }
                                }
                            }
                            items.forEach { item ->
                                val mediaItem = MediaItem(
                                    tmdbId = item.tmdbId,
                                    mediaType = if (item.mediaType == "tv") MediaType.TV else MediaType.MOVIE,
                                    title = item.title,
                                    posterPath = item.posterPath,
                                )
                                MediaCard(
                                    item = mediaItem,
                                    onOpen = { onOpenDetail(mediaItem) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                IconButton(onClick = { onDeleteItem(item) }) { IconDelete() }
                            }
                            if (items.isEmpty()) {
                                Text(
                                    stringResource(R.string.empty_list_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
