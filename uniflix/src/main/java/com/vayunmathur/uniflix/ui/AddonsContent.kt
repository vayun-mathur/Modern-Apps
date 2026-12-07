package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.platform.AddonRow

/**
 * Stateless addon-manager body: list + empty state. Split from [AddonsScreen]
 * so store-listing previews render without a ViewModel or database.
 */
@Composable
fun AddonsContent(
    rows: List<AddonRow>,
    adding: Boolean,
    refreshing: Boolean,
    onBack: () -> Unit,
    onAddClick: () -> Unit,
    onImportJsClick: () -> Unit,
    onToggle: (AddonRow) -> Unit,
    onSetDefault: (AddonRow) -> Unit,
    onClearDefault: () -> Unit,
    onMoveUp: (AddonRow) -> Unit,
    onMoveDown: (AddonRow) -> Unit,
    onRemove: (AddonRow) -> Unit,
    onRefresh: (AddonRow) -> Unit,
    onRefreshAll: () -> Unit,
    onOpenDetail: (addonDbId: Long) -> Unit,
) {
    AppScaffold(
        title = "Stream addons",
        onNavigateBack = onBack,
        actions = {
            IconButton(
                onClick = onRefreshAll, enabled = !refreshing,
                modifier = Modifier.semantics { contentDescription = "Refresh all addons" },
            ) { IconRefresh() }
            IconButton(
                onClick = onImportJsClick,
                modifier = Modifier.semantics { contentDescription = "Import .js plugin" },
            ) { IconUpload() }
            IconButton(
                onClick = onAddClick,
                modifier = Modifier.semantics { contentDescription = "Add addon" },
            ) { IconAdd() }
        },
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding), maxWidth = 1080.dp) {
            if (rows.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "No stream addons yet. Add one to enable playback.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onAddClick, enabled = !adding) { Text("Add addon") }
                        OutlinedButton(onClick = onImportJsClick, enabled = !adding) { Text("Import .js") }
                    }
                }
                return@DesktopMaxWidthContainer
            }
            // Same adaptive-grid pattern as MediaGridScreen/SearchScreen:
            // one column on a phone, two side by side on tablet width so
            // the list uses the width instead of stretching one card.
            LazyVerticalGrid(
                columns = GridCells.Adaptive(320.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(rows, key = { it.entity.dbId }) { row ->
                    AddonCard(
                        row = row,
                        onToggle = { onToggle(row) },
                        onSetDefault = { onSetDefault(row) },
                        onClearDefault = onClearDefault,
                        onMoveUp = { onMoveUp(row) },
                        onMoveDown = { onMoveDown(row) },
                        onRemove = { onRemove(row) },
                        onRefresh = { onRefresh(row) },
                        onOpenDetail = { onOpenDetail(row.entity.dbId) },
                    )
                }
                if (refreshing) {
                    item(span = { GridItemSpan(maxLineSpan) }) { Text("Loading\u2026") }
                }
            }
        }
    }
}
