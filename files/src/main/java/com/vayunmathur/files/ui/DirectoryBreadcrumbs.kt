package com.vayunmathur.files.ui

import android.content.ClipDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.files.R
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.FilesUiState
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import java.io.File

/**
 * Title slot for [DirectoryScreen]: the category title, or the breadcrumb trail. Screen-level
 * search is not rendered here — the scaffold owns it through its `search` slot, which replaces
 * this title while search is active.
 */
@Composable
internal fun DirectoryTitle(
    state: FilesUiState,
    actions: FilesActions,
    isCategory: Boolean,
    isReadOnly: Boolean,
) {
    DirectoryTitle(
        rootDirectory = state.rootDirectory,
        rootDisplayName = state.rootDisplayName,
        currentDirectory = state.currentDirectory,
        zipPath = state.zipPath,
        zipInternalPath = state.zipInternalPath,
        categoryTitle = state.categoryTitle,
        actions = actions,
        isCategory = isCategory,
        isReadOnly = isReadOnly,
    )
}

@Composable
internal fun DirectoryTitle(
    rootDirectory: File,
    rootDisplayName: String,
    currentDirectory: File,
    zipPath: File?,
    zipInternalPath: String,
    categoryTitle: String?,
    actions: FilesActions,
    isCategory: Boolean,
    isReadOnly: Boolean,
) {
    val root = rootDirectory
    val breadcrumbs =
        remember(
            currentDirectory,
            zipPath,
            zipInternalPath,
            rootDisplayName,
        ) {
            val crumbs = mutableListOf<Crumb>()
            val zp = zipPath
            if (zp == null) {
                fileAncestors(currentDirectory, root).forEach { f ->
                    crumbs.add(
                        Crumb(
                            displayName =
                                if (f.absolutePath ==
                                    root.absolutePath
                                ) {
                                    rootDisplayName
                                } else {
                                    f.name
                                },
                            realFile = f,
                            zipInternalPath = null,
                        ),
                    )
                }
            } else {
                val parent = zp.parentFile ?: root
                fileAncestors(parent, root).forEach { f ->
                    crumbs.add(
                        Crumb(
                            displayName =
                                if (f.absolutePath ==
                                    root.absolutePath
                                ) {
                                    rootDisplayName
                                } else {
                                    f.name
                                },
                            realFile = f,
                            zipInternalPath = null,
                        ),
                    )
                }
                crumbs.add(Crumb(displayName = zp.name, realFile = null, zipInternalPath = ""))
                var accum = ""
                for (seg in zipInternalPath.split("/").filter { it.isNotEmpty() }) {
                    accum = if (accum.isEmpty()) seg else "$accum/$seg"
                    crumbs.add(Crumb(displayName = seg, realFile = null, zipInternalPath = accum))
                }
            }
            crumbs
        }

    if (isCategory) {
        Text(
            categoryTitle.orEmpty(),
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    } else {
        val listState = rememberLazyListState()
        LaunchedEffect(breadcrumbs) {
            if (breadcrumbs.isNotEmpty()) {
                listState.scrollToItem(breadcrumbs.lastIndex)
            }
        }
        val currentFolderLabel = stringResource(R.string.cd_current_folder)
        LazyRow(
            state = listState,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(breadcrumbs) { index, crumb ->
                var isBreadcrumbDraggingOver by remember(crumb) {
                    mutableStateOf(false)
                }

                val canDrop = !isReadOnly && crumb.realFile != null && crumb.zipInternalPath == null
                val isCurrentCrumb = index == breadcrumbs.lastIndex

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier =
                            Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .background(
                                    if (isBreadcrumbDraggingOver) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                    } else {
                                        Color.Transparent
                                    },
                                    shape = MaterialTheme.shapes.small,
                                ).then(
                                    if (canDrop) {
                                        Modifier.dragAndDropTarget(
                                            shouldStartDragAndDrop = { event ->
                                                event.mimeTypes().contains(
                                                    ClipDescription.MIMETYPE_TEXT_PLAIN,
                                                )
                                            },
                                            target =
                                                remember(crumb.realFile.absolutePath) {
                                                    dropTarget(
                                                        onDragStateChange = { isBreadcrumbDraggingOver = it },
                                                        onDrop = { sources ->
                                                            actions.moveToBreadcrumb(sources, crumb.realFile)
                                                        },
                                                    )
                                                },
                                        )
                                    } else {
                                        Modifier
                                    },
                                ).semantics {
                                    role = Role.Button
                                    if (isCurrentCrumb) {
                                        stateDescription = currentFolderLabel
                                    }
                                }.clickable {
                                    val rf = crumb.realFile
                                    if (rf != null) {
                                        if (zipPath != null) {
                                            actions.navigateToZipParentRealFolder(rf)
                                        } else {
                                            actions.navigateTo(rf)
                                        }
                                    } else {
                                        actions.navigateToZipInternalPath(crumb.zipInternalPath ?: "")
                                    }
                                }.padding(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = crumb.displayName,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                        )
                    }
                    if (index < breadcrumbs.size - 1) {
                        Box(Modifier.clearAndSetSemantics {}) {
                            IconChevronRight(tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        }
    }
}
