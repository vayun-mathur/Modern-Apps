package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.platform.LibraryUiState
import com.vayunmathur.appstore.platform.SourceFilter
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.Text

/** Horizontal source-repo filter chip carousel with total per-repo counts for the Library tab. */
@Composable
internal fun LibrarySourceFilterCarousel(
    state: LibraryUiState,
    onSelect: (SourceFilter) -> Unit,
) {
    LazyRow(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(
            SourceFilter.entries.filter { it != SourceFilter.WATCH_FACES || state.watchConnected },
            key = { it.name },
        ) { filter ->
            FilterChip(
                selected = state.filter == filter,
                onClick = { onSelect(filter) },
                label = {
                    Text(
                        stringResource(
                            R.string.filter_with_count,
                            stringResource(filter.labelRes()),
                            state.counts[filter] ?: 0,
                        ),
                    )
                },
            )
        }
    }
}
