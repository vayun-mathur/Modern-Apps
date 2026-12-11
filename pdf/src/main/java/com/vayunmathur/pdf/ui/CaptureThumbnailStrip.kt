package com.vayunmathur.pdf.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ReorderableItem
import com.vayunmathur.library.ui.rememberReorderableLazyListState
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.data.CapturedImage
import com.vayunmathur.pdf.ui.components.SubcroppedImage

/**
 * Reorderable strip of captured page thumbnails + add-page tile. Renders horizontally in
 * [CapturePdfScreen]'s bottom bar on compact/medium windows and vertically in the side rail on
 * expanded windows.
 */
@Composable
internal fun CaptureThumbnailStrip(
    images: List<CapturedImage>,
    selectedIndex: Int?,
    thumbnailSizePx: Int,
    addPageDesc: String,
    vertical: Boolean,
    onSelectPage: (Int?) -> Unit,
    onMove: (Int, Int) -> Unit,
) {
    val lazyListState = rememberLazyListState()
    val reorderState =
        rememberReorderableLazyListState(lazyListState) { from, to ->
            if (to.index >= images.size || from.index >= images.size) return@rememberReorderableLazyListState
            onMove(from.index, to.index)
        }

    @Composable
    fun ThumbnailTile(
        index: Int,
        img: CapturedImage,
    ) {
        val pageDesc = stringResource(R.string.captured_page_number, index + 1)
        val isSelected = selectedIndex == index
        Box(
            modifier =
                Modifier
                    .size(80.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(
                        width = 2.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        shape = RoundedCornerShape(8.dp),
                    ).semantics {
                        contentDescription = pageDesc
                        selected = isSelected
                    }.clickable(role = Role.Button) { onSelectPage(index) },
            contentAlignment = Alignment.Center,
        ) {
            SubcroppedImage(
                image = img,
                thumbnailSizePx = thumbnailSizePx,
            )
        }
    }

    @Composable
    fun AddTile() {
        Box(
            modifier =
                Modifier
                    .size(80.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .semantics { contentDescription = addPageDesc }
                    .clickable(role = Role.Button) { onSelectPage(null) },
            contentAlignment = Alignment.Center,
        ) {
            IconAdd()
        }
    }

    if (vertical) {
        LazyColumn(
            state = lazyListState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(
                images,
                key = { index, img -> if (img.id != 0L) img.id else "${img.uri}#$index" },
            ) { index, img ->
                val itemKey: Any = if (img.id != 0L) img.id else "${img.uri}#$index"
                ReorderableItem(reorderState = reorderState, key = itemKey) {
                    ThumbnailTile(index, img)
                }
            }
            item { AddTile() }
        }
    } else {
        LazyRow(
            state = lazyListState,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(
                images,
                key = { index, img -> if (img.id != 0L) img.id else "${img.uri}#$index" },
            ) { index, img ->
                val itemKey: Any = if (img.id != 0L) img.id else "${img.uri}#$index"
                ReorderableItem(reorderState = reorderState, key = itemKey) {
                    ThumbnailTile(index, img)
                }
            }
            item { AddTile() }
        }
    }
}
