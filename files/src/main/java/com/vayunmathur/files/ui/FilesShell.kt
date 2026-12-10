package com.vayunmathur.files.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.files.R
import com.vayunmathur.files.platform.FileBrowserItem
import com.vayunmathur.files.platform.FileCategory
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.FilesViewModel
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DrawerValue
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
import com.vayunmathur.library.ui.ModalDrawerSheet
import com.vayunmathur.library.ui.ModalNavigationDrawer
import com.vayunmathur.library.ui.NavigationDrawerItem
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberDrawerState
import kotlinx.coroutines.launch
import java.io.File


/**
 * The chrome that is the same on every destination: the all-files permission gate and the
 * navigation drawer. Dialogs are navigation destinations inside the nav host (see
 * `filesDialogEntries`), so none are rendered here.
 *
 * Wraps the nav host rather than living inside it, so the drawer is not rebuilt on every navigation
 * and stays open across one. [content] is handed the callback that opens it, because the drawer state
 * belongs here but the buttons that open it are on the individual screens.
 */
@Composable
fun FilesShell(
    viewModel: FilesViewModel,
    actions: FilesActions,
    content: @Composable (openDrawer: () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val isFilesGranted by viewModel.isFilesGranted.collectAsState()

    val filesLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            viewModel.refreshPermissions()
        }

    if (!isFilesGranted) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(32.dp),
            ) {
                Text(
                    stringResource(UiR.string.permission_purpose_all_files),
                    textAlign = TextAlign.Center,
                )
                Button(
                    onClick = {
                        val intent =
                            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                data = Uri.fromParts(
                                    "package", context.packageName, null
                                )
                            }
                        try {
                            filesLauncher.launch(intent)
                        } catch (_: android.content.ActivityNotFoundException) {
                            runCatching {
                                filesLauncher.launch(
                                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                                )
                            }
                        }
                    }) { Text(stringResource(R.string.grant_all_files_access)) }
            }
        }
    } else {
        val bookmarks by viewModel.bookmarks.collectAsState()
        val drawerState = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()

        // Exactly one collector for the system trash-consent dialogs, above the nav host:
        // both the directory delete flow and the trash screen emit into the same flow.
        val trashRequestFailedMessage = stringResource(R.string.trash_request_failed)
        val trashConsentLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
                viewModel.onTrashConsentResult(result.resultCode == android.app.Activity.RESULT_OK)
            }
        LaunchedEffect(Unit) {
            viewModel.trashConsentRequests.collect { pendingIntent ->
                try {
                    trashConsentLauncher.launch(
                        androidx.activity.result.IntentSenderRequest.Builder(pendingIntent.intentSender).build(),
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    viewModel.showMessage(trashRequestFailedMessage)
                }
            }
        }

        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                ModalDrawerSheet {
                    FilesDrawer(
                        bookmarks = bookmarks,
                        actions = actions,
                        closeDrawer = { scope.launch { drawerState.close() } },
                    )
                }
            },
        ) {
            content { scope.launch { drawerState.open() } }
        }
    }
}


/** The slide-out navigation drawer: jump to any page without going Home first. */
@Composable
internal fun FilesDrawer(
    bookmarks: List<FileBrowserItem>,
    actions: FilesActions,
    closeDrawer: () -> Unit,
) {
    fun go(action: () -> Unit) { action(); closeDrawer() }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(16.dp),
        )
        NavigationDrawerItem(
            label = { Text(stringResource(UiR.string.home)) },
            icon = { IconHome() },
            selected = false,
            onClick = { go { actions.goHome() } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.internal_storage)) },
            icon = { IconFolder() },
            selected = false,
            onClick = { go { actions.openInternalStorage() } },
        )
        HomeSectionHeader(stringResource(R.string.categories))
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.cat_images)) },
            icon = { IconImage(tint = COLOR_IMAGE) },
            selected = false,
            onClick = { go { actions.openCategory(FileCategory.IMAGES) } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.cat_videos)) },
            icon = { IconVideoCamera(tint = COLOR_VIDEO) },
            selected = false,
            onClick = { go { actions.openCategory(FileCategory.VIDEOS) } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.cat_audio)) },
            icon = { IconLibraryMusic(tint = COLOR_AUDIO) },
            selected = false,
            onClick = { go { actions.openCategory(FileCategory.AUDIO) } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.cat_documents)) },
            icon = { IconDescription(tint = COLOR_DOC) },
            selected = false,
            onClick = { go { actions.openCategory(FileCategory.DOCUMENTS) } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.cat_downloads)) },
            icon = { IconDownload(tint = COLOR_APK) },
            selected = false,
            onClick = { go { actions.openCategory(FileCategory.DOWNLOADS) } },
        )
        NavigationDrawerItem(
            label = { Text(stringResource(R.string.trash)) },
            icon = { IconDelete() },
            selected = false,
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
                    selected = false,
                    onClick = { go { bm.realFile?.let { actions.openBookmark(it) } } },
                )
            }
        }
    }
}

/**
 * The "install unknown apps" settings screen for this package, so the user can grant Files
 * permission to install APKs. Scoped to our package via the `package:` URI.
 */
internal fun unknownAppSourcesSettings(context: android.content.Context): Intent =
    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }

internal fun fileAncestors(from: File?, upTo: File?): List<File> = buildList {
    var p = from
    while (p != null) {
        add(0, p)
        if (upTo != null && p.absolutePath == upTo.absolutePath) break
        p = p.parentFile
    }
}

internal data class Crumb(
    val displayName: String,
    val realFile: File?,
    val zipInternalPath: String?, // non-null = zip mode crumb
)

fun dropTarget(
    onDragStateChange: (Boolean) -> Unit,
    onDrop: (List<File>) -> Unit
) = object : DragAndDropTarget {
    override fun onDrop(event: DragAndDropEvent): Boolean {
        onDragStateChange(false)
        val clipData = event.toAndroidDragEvent().clipData ?: return false
        if (clipData.itemCount == 0) return false
        val files = (0 until clipData.itemCount).mapNotNull {
            val txt = clipData.getItemAt(it).text?.toString() ?: return@mapNotNull null
            val f = File(txt)
            if (f.exists()) f else null
        }
        if (files.isEmpty()) return false
        onDrop(files)
        return true
    }
    override fun onEntered(event: DragAndDropEvent) { onDragStateChange(true) }
    override fun onExited(event: DragAndDropEvent) { onDragStateChange(false) }
    override fun onEnded(event: DragAndDropEvent) { onDragStateChange(false) }
}
