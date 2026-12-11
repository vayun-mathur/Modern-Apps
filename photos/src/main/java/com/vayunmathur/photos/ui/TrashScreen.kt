package com.vayunmathur.photos.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconUnarchive
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.photos.R
import com.vayunmathur.photos.Route
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.platform.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Stateless trash grid, rendered from a preview with placeholder thumbnails. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(
    backStack: NavBackStack<Route>,
    photos: List<Photo>,
    selectedIds: List<Long>,
    onToggleSelection: (Long) -> Unit = {},
    onClearSelection: () -> Unit = {},
    onRestore: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    onDeleteAll: () -> Unit = {},
    thumbnail: @Composable (Photo, Modifier) -> Unit = { photo, modifier ->
        ImageLoader.PhotoItem(photo, modifier)
    },
) {
    var columnCount by LocalColumnCount.current
    val gridColumns = adaptivePhotoGridColumns(columnCount)
    val resources = LocalResources.current
    val isSelectionMode = selectedIds.isNotEmpty()
    val initialGrouping = remember { groupPhotosByMonth(photos, resources) }
    val photosGroupedByMonth by produceState(initialValue = initialGrouping, photos, resources) {
        value = withContext(Dispatchers.Default) { groupPhotosByMonth(photos, resources) }
    }
    AppScaffold(
        title = if (isSelectionMode) {
            pluralStringResource(R.plurals.items_selected, selectedIds.size, selectedIds.size)
        } else {
            stringResource(R.string.label_trash)
        },
        onNavigateBack = if (isSelectionMode) null else ({ backStack.pop() }),
        onClose = if (isSelectionMode) ({ onClearSelection() }) else null,
        actions = {
            if (isSelectionMode) {
                IconButton(onClick = onRestore) { IconUnarchive() }
                IconButton(onClick = onDeleteSelected) { IconDelete() }
            } else if (photos.isNotEmpty()) {
                IconButton(onClick = onDeleteAll) { IconDelete() }
            }
        },
    ) { paddingValues ->
        if (photos.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.trash_is_empty),
                modifier = Modifier.fillMaxSize().padding(paddingValues),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pinchToZoomColumns({ columnCount }, { columnCount = it }),
            ) {
                LazyVerticalGrid(
                    GridCells.Fixed(gridColumns),
                    Modifier.padding(paddingValues),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    photosGroupedByMonth.forEach { (month, photosInMonth) ->
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                month,
                                Modifier.padding(top = 16.dp, bottom = 8.dp, start = 16.dp),
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }
                        items(photosInMonth, { it.id }, contentType = { "photo_thumbnail" }) { photo ->
                            ImageLoader.SelectablePhotoItem(
                                photo = photo,
                                isSelected = photo.id in selectedIds,
                                isSelectionMode = isSelectionMode,
                                onToggleSelection = { onToggleSelection(photo.id) },
                                onClick = { onToggleSelection(photo.id) },
                                thumbnail = thumbnail,
                            )
                        }
                    }
                }
            }
        }
    }
}
