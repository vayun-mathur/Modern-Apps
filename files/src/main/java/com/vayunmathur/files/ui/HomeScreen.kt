package com.vayunmathur.files.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.files.R
import com.vayunmathur.files.platform.FileCategory
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.HomeUiState
import com.vayunmathur.files.platform.StorageInfo
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDescription
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.IconLibraryMusic
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.IconVideoCamera
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SnackbarHost
import com.vayunmathur.library.ui.SnackbarHostState
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth

private val HOME_MAX_WIDTH = 840.dp

@Composable
fun HomeScreen(
    home: HomeUiState,
    actions: FilesActions,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onOpenDrawer: () -> Unit = {},
) {
    val context = LocalContext.current
    val expanded = isExpandedWidth()
    AppScaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        navigationIcon = {
            if (!LocalPermanentDrawerVisible.current) {
                IconButton(onClick = onOpenDrawer) { IconMenu() }
            }
        },
        title = stringResource(R.string.app_name),
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = HOME_MAX_WIDTH,
        ) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (expanded && home.storage != null) {
                    item {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StorageCard(home.storage, modifier = Modifier.weight(1f))
                            Column(Modifier.weight(1f)) {
                                HomeRow(
                                    leading = { IconFolder(tint = MaterialTheme.colorScheme.primary) },
                                    title = stringResource(R.string.internal_storage),
                                    subtitle =
                                        Formatter.formatShortFileSize(
                                            context,
                                            home.storage.totalBytes,
                                        ),
                                    onClick = { actions.openInternalStorage() },
                                )
                                HomeRow(
                                    leading = { IconDelete(tint = MaterialTheme.colorScheme.outline) },
                                    title = stringResource(R.string.trash),
                                    subtitle = stringResource(R.string.trash_auto_delete_note),
                                    onClick = { actions.openTrash() },
                                )
                            }
                        }
                    }
                } else {
                    home.storage?.let { s ->
                        item {
                            StorageCard(s, modifier = Modifier.fillMaxWidth().padding(16.dp))
                        }
                    }

                    item {
                        HomeRow(
                            leading = { IconFolder(tint = MaterialTheme.colorScheme.primary) },
                            title = stringResource(R.string.internal_storage),
                            subtitle =
                                home.storage?.let {
                                    Formatter.formatShortFileSize(context, it.totalBytes)
                                },
                            onClick = { actions.openInternalStorage() },
                        )
                    }

                    item {
                        HomeRow(
                            leading = { IconDelete(tint = MaterialTheme.colorScheme.outline) },
                            title = stringResource(R.string.trash),
                            subtitle = stringResource(R.string.trash_auto_delete_note),
                            onClick = { actions.openTrash() },
                        )
                    }
                }

                item { HomeSectionHeader(stringResource(R.string.categories)) }
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CategoryTile(
                            label = stringResource(R.string.cat_images),
                            icon = { IconImage(tint = COLOR_IMAGE) },
                            onClick = { actions.openCategory(FileCategory.IMAGES) },
                        )
                        CategoryTile(
                            label = stringResource(R.string.cat_videos),
                            icon = { IconVideoCamera(tint = COLOR_VIDEO) },
                            onClick = { actions.openCategory(FileCategory.VIDEOS) },
                        )
                        CategoryTile(
                            label = stringResource(R.string.cat_audio),
                            icon = { IconLibraryMusic(tint = COLOR_AUDIO) },
                            onClick = { actions.openCategory(FileCategory.AUDIO) },
                        )
                        CategoryTile(
                            label = stringResource(R.string.cat_documents),
                            icon = { IconDescription(tint = COLOR_DOC) },
                            onClick = { actions.openCategory(FileCategory.DOCUMENTS) },
                        )
                        CategoryTile(
                            label = stringResource(R.string.cat_downloads),
                            icon = { IconDownload(tint = COLOR_APK) },
                            onClick = { actions.openCategory(FileCategory.DOWNLOADS) },
                        )
                    }
                }

                if (home.bookmarks.isNotEmpty()) {
                    item { HomeSectionHeader(stringResource(R.string.bookmarks)) }
                    items(home.bookmarks, key = { "bm:" + it.key }) { bm ->
                        HomeRow(
                            leading = { IconFolder(tint = MaterialTheme.colorScheme.outline) },
                            title = bm.name,
                            subtitle = null,
                            onClick = { bm.realFile?.let { actions.openBookmark(it) } },
                            trailing = {
                                IconButton(
                                    onClick = { bm.realFile?.let { actions.removeBookmark(it) } },
                                ) {
                                    IconClear(
                                        contentDescription =
                                            stringResource(
                                                R.string.cd_remove_bookmark,
                                                bm.name,
                                            ),
                                    )
                                }
                            },
                        )
                    }
                }

                if (home.hasLoadedRecents && home.recents.isNotEmpty()) {
                    item { HomeSectionHeader(stringResource(R.string.recent_files)) }
                    items(home.recents, key = { "rc:" + it.key }) { r ->
                        HomeRow(
                            leading = { FileLeading(r, false, 40.dp) },
                            title = r.name,
                            subtitle = r.size?.let { Formatter.formatShortFileSize(context, it) },
                            onClick = {
                                if (r.name.endsWith(".apk", ignoreCase = true) && r.realFile != null) {
                                    actions.installApk(r)
                                } else {
                                    actions.openFile(r)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageCard(
    storage: StorageInfo,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Card(modifier = modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(
                stringResource(R.string.internal_storage),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.size(10.dp))
            val fraction =
                if (storage.totalBytes > 0) {
                    (storage.usedBytes.toFloat() / storage.totalBytes).coerceIn(0f, 1f)
                } else {
                    0f
                }
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.size(10.dp))
            Text(
                stringResource(
                    R.string.storage_usage,
                    Formatter.formatShortFileSize(context, storage.usedBytes),
                    Formatter.formatShortFileSize(context, storage.totalBytes),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun CategoryTile(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick)
                .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { icon() }
        Spacer(Modifier.size(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HomeRow(
    leading: @Composable () -> Unit,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { leading() }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
internal fun HomeSectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier =
            Modifier
                .padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
                .semantics { heading() },
    )
}
