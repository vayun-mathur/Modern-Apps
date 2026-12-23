package com.vayunmathur.pdf.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DrawerState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalDrawerSheet
import com.vayunmathur.library.ui.ModalNavigationDrawer
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.VerticalDivider
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.SafeOutlineItem

/**
 * Reusable bookmarks list used by both [PdfOutlineDrawer] (compact/medium modal drawer)
 * and [SafePdfViewerChrome] (permanent side panel on expanded windows).
 */
@Composable
internal fun PdfOutlinePane(
    outline: List<SafeOutlineItem>,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
    showStartDivider: Boolean = false,
    topPadding: Dp = 0.dp,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        tonalElevation = if (showStartDivider) 1.dp else 0.dp,
    ) {
        Row(Modifier.fillMaxSize()) {
            if (showStartDivider) {
                VerticalDivider(Modifier.fillMaxHeight())
            }
            Column(Modifier.fillMaxSize().padding(top = topPadding)) {
                Text(
                    text = stringResource(R.string.outline),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .padding(16.dp)
                            .semantics { heading() },
                )
                HorizontalDivider()
                LazyColumn(Modifier.fillMaxSize()) {
                    items(outline) { entry ->
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clickable(role = Role.Button) { onSelectPage(entry.page) }
                                    .padding(
                                        start = (16 + entry.level.coerceIn(0, 6) * 14).dp,
                                        end = 16.dp,
                                        top = 12.dp,
                                        bottom = 12.dp,
                                    ),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The bookmarks drawer wrapped around the reader.
 *
 * Split out of [SafePdfViewerScreen] because it needs nothing from the native document —
 * just the already-read [outline] — so a `@Preview` can render it. See
 * `src/screenshotTest`, which is where the store listing images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfOutlineDrawer(
    outline: List<SafeOutlineItem>,
    drawerState: DrawerState,
    onSelectPage: (Int) -> Unit,
    content: @Composable () -> Unit,
) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            ModalDrawerSheet(Modifier.fillMaxWidth(0.82f)) {
                PdfOutlinePane(
                    outline = outline,
                    onSelectPage = onSelectPage,
                )
            }
        },
        content = content,
    )
}
