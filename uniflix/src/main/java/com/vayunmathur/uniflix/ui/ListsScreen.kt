package com.vayunmathur.uniflix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.platform.ListsViewModel

/** Local user lists host: collects lists and their items for [ListsContent]. */
@Composable
fun ListsScreen(onBack: (() -> Unit)?, onOpenDetail: (MediaItem) -> Unit) {
    val vm: ListsViewModel = viewModel()
    val lists by vm.lists.collectAsState(initial = emptyList())
    val listsWithItems = lists.map { list ->
        val items by vm.items(list.id).collectAsState(initial = emptyList())
        list to items
    }
    ListsContent(
        lists = listsWithItems,
        onBack = onBack,
        onCreateList = { vm.createList(it) },
        onDeleteList = { vm.deleteList(it) },
        onRenameList = { list, name -> vm.renameList(list, name) },
        onDeleteItem = { vm.deleteItem(it) },
        onOpenDetail = onOpenDetail,
    )
}
