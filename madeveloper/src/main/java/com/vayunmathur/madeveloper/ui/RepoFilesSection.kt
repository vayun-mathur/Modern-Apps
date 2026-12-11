package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.library.ui.friendlyErrorMessage
import com.vayunmathur.madeveloper.domain.RepoBrowserState

/** Files filter input, directory breadcrumbs, and tree error card for a repository screen. */
@Composable
fun RepoFilesSection(
    browser: RepoBrowserState,
    filter: String,
    onFilterChange: (String) -> Unit,
    onClearFocus: () -> Unit,
    treeError: String?,
    onNavigateTree: (String) -> Unit,
    onRetryTree: () -> Unit,
) {
    DashboardSection(
        title = "Files",
        leadingIcon = { modifier, tint -> IconFolder(modifier, tint) },
    ) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            TextField(
                value = filter,
                onValueChange = onFilterChange,
                label = { Text("Filter files") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onClearFocus() }),
                trailingIcon =
                    if (filter.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { onFilterChange("") },
                                modifier = Modifier.semantics { contentDescription = "Clear filter" },
                            ) {
                                IconClose(Modifier.clearAndSetSemantics {})
                            }
                        }
                    } else {
                        null
                    },
                modifier = Modifier.fillMaxWidth(),
            )
            BreadcrumbRow(
                path = browser.path,
                breadcrumbs = browser.breadcrumbs,
                onNavigate = onNavigateTree,
                onUp = { onNavigateTree(browser.path.substringBeforeLast('/', "")) },
            )
            treeError?.let { error ->
                ErrorCard(
                    title = "Couldn't load files",
                    message = friendlyErrorMessage(error),
                    onRetry = onRetryTree,
                )
            }
        }
    }
}

@Composable
private fun BreadcrumbRow(
    path: String,
    breadcrumbs: List<Pair<String, String>>,
    onNavigate: (String) -> Unit,
    onUp: () -> Unit,
) {
    if (path.isEmpty()) {
        Text(
            "Repository root",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        TextButton(onClick = { onNavigate("") }) { Text("Root", maxLines = 1) }
        for ((label, target) in breadcrumbs) {
            Text(
                "/",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics {},
            )
            TextButton(onClick = { onNavigate(target) }) { Text(label, maxLines = 1) }
        }
        TextButton(onClick = onUp) { Text("Up", maxLines = 1) }
    }
}
