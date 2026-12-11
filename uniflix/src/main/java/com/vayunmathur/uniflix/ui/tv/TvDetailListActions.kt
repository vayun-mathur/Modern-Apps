package com.vayunmathur.uniflix.ui.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.platform.DetailUiState
import com.vayunmathur.uniflix.platform.DetailViewModel

/** Watchlist toggle + add-to-list picker hosting on TV Detail. */
@Composable
internal fun TvDetailListActions(state: DetailUiState, vm: DetailViewModel) {
    TvButton(
        text = stringResource(
            if (state.watchlisted) R.string.in_my_list else R.string.add_to_my_list,
        ),
        onClick = vm::toggleWatchlist,
    )
    val userLists by vm.userLists().collectAsState(initial = emptyList())
    var showListPicker by rememberSaveable { mutableStateOf(false) }
    TvButton(
        text = stringResource(R.string.add_to_list),
        onClick = { showListPicker = true },
    )
    if (showListPicker) {
        TvAddToListPicker(
            lists = userLists,
            onDismiss = { showListPicker = false },
            onAddToList = { list ->
                vm.addToList(list.id)
                showListPicker = false
            },
            onCreateListAndAdd = { name ->
                vm.createListAndAdd(name)
                showListPicker = false
            },
        )
    }
}
