package com.vayunmathur.code.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.code.R
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconFolder

/** Stateless folder-picker body, rendered directly by screenshot previews. */
@Composable
fun FolderBrowserContent(
    path: String,
    dirNames: List<String>,
    showParent: Boolean,
    onOpenCurrent: () -> Unit,
    onParent: () -> Unit,
    onOpenDir: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
        Column(modifier) {
            Text(
                text = path,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Button(
                onClick = onOpenCurrent,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) { Text(stringResource(R.string.open_this_folder)) }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()

            LazyColumn(Modifier.fillMaxSize()) {
                if (showParent) {
                    item(key = "..") {
                        // The parent is the previous stack entry: popping lands on it.
                        FolderRow(name = "..", onClick = onParent)
                    }
                }
                items(dirNames, key = { it }) { name ->
                    FolderRow(
                        name = name,
                        onClick = { onOpenDir(name) },
                    )
                }
            }
        }
}

@Composable
private fun FolderRow(name: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconFolder(Modifier.width(24.dp))
        Text(text = name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconChevronRight(Modifier.width(20.dp))
    }
}
