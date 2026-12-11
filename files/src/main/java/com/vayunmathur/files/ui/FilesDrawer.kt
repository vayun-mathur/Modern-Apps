package com.vayunmathur.files.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.files.R
import com.vayunmathur.files.Route
import com.vayunmathur.files.platform.FileBrowserItem
import com.vayunmathur.files.platform.FileCategory
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDescription
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.IconLibraryMusic
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.IconVideoCamera
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.NavigationDrawerItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.R as UiR

/** The navigation drawer content: jump to any page without going Home first. */
@Composable
internal fun FilesDrawer(
    bookmarks: List<FileBrowserItem>,
    actions: FilesActions,
    closeDrawer: () -> Unit,
    activeRoute: Route? = null,
) {
    fun go(action: () -> Unit) {
        action()
        closeDrawer()
    }
    val bookmarkPaths = bookmarks.mapNotNull { it.realFile?.absolutePath }.toSet()
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            modifier =
                Modifier
                    .padding(16.dp)
                    .semantics { heading() },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(UiR.string.home)) },
            icon = { IconHome() },
            selected = activeRoute == Route.Home,
            onClick = { go { actions.goHome() } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.internal_storage)) },
            icon = { IconFolder() },
            selected = activeRoute is Route.Directory && activeRoute.path !in bookmarkPaths,
            onClick = { go { actions.openInternalStorage() } },
        )
        HomeSectionHeader(stringResource(R.string.categories))
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.cat_images)) },
            icon = { IconImage(tint = COLOR_IMAGE) },
            selected = activeRoute == Route.Category(FileCategory.IMAGES),
            onClick = { go { actions.openCategory(FileCategory.IMAGES) } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.cat_videos)) },
            icon = { IconVideoCamera(tint = COLOR_VIDEO) },
            selected = activeRoute == Route.Category(FileCategory.VIDEOS),
            onClick = { go { actions.openCategory(FileCategory.VIDEOS) } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.cat_audio)) },
            icon = { IconLibraryMusic(tint = COLOR_AUDIO) },
            selected = activeRoute == Route.Category(FileCategory.AUDIO),
            onClick = { go { actions.openCategory(FileCategory.AUDIO) } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.cat_documents)) },
            icon = { IconDescription(tint = COLOR_DOC) },
            selected = activeRoute == Route.Category(FileCategory.DOCUMENTS),
            onClick = { go { actions.openCategory(FileCategory.DOCUMENTS) } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.cat_downloads)) },
            icon = { IconDownload(tint = COLOR_APK) },
            selected = activeRoute == Route.Category(FileCategory.DOWNLOADS),
            onClick = { go { actions.openCategory(FileCategory.DOWNLOADS) } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.trash)) },
            icon = { IconDelete() },
            selected = activeRoute == Route.Trash,
            onClick = { go { actions.openTrash() } },
        )
        if (bookmarks.isNotEmpty()) {
            HomeSectionHeader(stringResource(R.string.bookmarks))
            bookmarks.forEach { bm ->
                NavigationDrawerItem(
                    label = {
                        Text(
                            bm.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    icon = { IconStar() },
                    selected =
                        activeRoute is Route.Directory &&
                            bm.realFile?.absolutePath == activeRoute.path,
                    onClick = { go { bm.realFile?.let { actions.openBookmark(it) } } },
                )
            }
        }
    }
}
