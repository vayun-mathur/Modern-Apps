package com.vayunmathur.uniflix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.uniflix.data.UserListItem
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.platform.ListsViewModel
import kotlinx.coroutines.launch

/** Local user lists host: collects lists and their items for [ListsContent]. */
@Composable
fun ListsScreen(onBack: (() -> Unit)?, onOpenDetail: (MediaItem) -> Unit) {
    val vm: ListsViewModel = viewModel()
    val lists by vm.lists.collectAsState(initial = emptyList())
    val hasLoaded by vm.hasLoadedLists.collectAsState()
    // One stable items map keyed by list id (the TV pattern): a single
    // collector per list, restarted only when the set of list ids changes,
    // instead of collecting flows inside composition.
    val itemsByList = remember { mutableStateMapOf<Long, List<UserListItem>>() }
    LaunchedEffect(lists.map { it.id }) {
        itemsByList.keys.retainAll(lists.map { it.id }.toSet())
        lists.forEach { list ->
            launch { vm.items(list.id).collect { itemsByList[list.id] = it } }
        }
    }
    ListsContent(
        lists = lists.map { list -> list to itemsByList[list.id].orEmpty() },
        onBack = onBack,
        hasLoaded = hasLoaded,
        onCreateList = { vm.createList(it) },
        onDeleteList = { vm.deleteList(it) },
        onRenameList = { list, name -> vm.renameList(list, name) },
        onDeleteItem = { vm.deleteItem(it) },
        onOpenDetail = onOpenDetail,
    )
}
