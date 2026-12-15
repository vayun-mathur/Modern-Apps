package com.vayunmathur.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.files.data.saf.DocumentPickerScreen
import com.vayunmathur.files.intents.PickerMode
import com.vayunmathur.files.platform.FileBrowserItem
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.FilesUiState
import com.vayunmathur.files.platform.SortBy
import com.vayunmathur.files.platform.TrashUiState
import com.vayunmathur.files.platform.ViewMode
import com.vayunmathur.files.ui.AllFilesPermissionGate
import com.vayunmathur.files.ui.DirectoryOverflowMenuItems
import com.vayunmathur.files.ui.DirectoryScreen
import com.vayunmathur.files.ui.DirectorySelectionMenuItems
import com.vayunmathur.files.ui.TextEditorLoadFailedScreen
import com.vayunmathur.files.ui.TextEditorLoadedContent
import com.vayunmathur.files.ui.TrashScreen
import com.vayunmathur.files.ui.dialogs.OptimizeSpaceDialog
import com.vayunmathur.files.ui.dialogs.PropertiesDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import java.io.File

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val ROOT = "/storage/emulated/0"
private const val FIXED_LAST_MODIFIED = 1_751_328_000_000L

/**
 * Translation-context screenshot previews (`group = "translate"`) covering every
 * non-store UI state in `:files` — empty/error states, open overflow and selection menus,
 * permission gate, SAF picker modes, text editor states, dialogs, and snackbars.
 */
class TranslatePreviews {
    private fun dir(path: String) =
        FileBrowserItem(
            name = path.substringAfterLast('/'),
            isDirectory = true,
            size = null,
            realFile = File(path),
            zipInnerPath = null,
            key = path,
            lastModified = FIXED_LAST_MODIFIED,
        )

    private fun file(
        path: String,
        size: Long,
    ) = FileBrowserItem(
        name = path.substringAfterLast('/'),
        isDirectory = false,
        size = size,
        realFile = File(path),
        zipInnerPath = null,
        key = path,
        lastModified = FIXED_LAST_MODIFIED,
    )

    private fun sampleBrowseState(
        viewMode: ViewMode = ViewMode.LIST,
        showHidden: Boolean = false,
        selectedPaths: Set<FileBrowserItem> = emptySet(),
        hasIncomingUris: Boolean = false,
    ): FilesUiState =
        FilesUiState(
            rootDirectory = File(ROOT),
            rootDisplayName = "Pixel 9 Pro",
            currentDirectory = File(ROOT),
            directories =
                listOf(
                    dir("$ROOT/DCIM"),
                    dir("$ROOT/Documents"),
                    dir("$ROOT/Download"),
                ),
            files =
                listOf(
                    file("$ROOT/backup-2026-07.zip", 48_301_772),
                    file("$ROOT/reading-list.md", 12_408),
                ),
            selectedPaths = selectedPaths,
            hasIncomingUris = hasIncomingUris,
            viewMode = viewMode,
            showHidden = showHidden,
        )

    @Composable
    private fun MenuOverlayFrame(
        background: @Composable () -> Unit,
        menuContent: @Composable ColumnScope.() -> Unit,
    ) {
        Box(Modifier.fillMaxSize()) {
            background()
            Surface(
                shape = MaterialTheme.shapes.extraSmall,
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 3.dp,
                shadowElevation = 3.dp,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 88.dp, end = 12.dp),
            ) {
                Column(
                    modifier = Modifier.width(IntrinsicSize.Max).padding(vertical = 8.dp),
                    content = menuContent,
                )
            }
        }
    }

    @Composable
    private fun SnackbarOverlayFrame(
        messages: List<String>,
        background: @Composable () -> Unit,
    ) {
        Box(Modifier.fillMaxSize()) {
            background()
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
            ) {
                messages.forEach { message ->
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        shadowElevation = 6.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "90-permission-gate", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90PermissionGate() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                AllFilesPermissionGate(onRequestAccess = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-empty-paste-bar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91EmptyPasteBar() {
        DynamicTheme(darkTheme = true) {
            DirectoryScreen(
                state =
                    FilesUiState(
                        rootDirectory = File(ROOT),
                        rootDisplayName = "Pixel 9 Pro",
                        currentDirectory = File("$ROOT/Documents"),
                        clipboardCount = 3,
                    ),
                actions = FilesActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92SearchEmpty() {
        DynamicTheme(darkTheme = true) {
            DirectoryScreen(
                state =
                    FilesUiState(
                        rootDirectory = File(ROOT),
                        rootDisplayName = "Pixel 9 Pro",
                        currentDirectory = File("$ROOT/Documents"),
                        isSearchActive = true,
                        searchQuery = "budget",
                    ),
                actions = FilesActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-search-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93SearchLoading() {
        DynamicTheme(darkTheme = true) {
            DirectoryScreen(
                state =
                    FilesUiState(
                        rootDirectory = File(ROOT),
                        rootDisplayName = "Pixel 9 Pro",
                        currentDirectory = File("$ROOT/Documents"),
                        isSearchActive = true,
                        searchQuery = "invoice",
                        searchResults = emptyList(),
                        isSearchLoading = true,
                    ),
                actions = FilesActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-overflow-menu-list", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94OverflowMenuList() {
        val state = sampleBrowseState(viewMode = ViewMode.LIST, showHidden = false)
        DynamicTheme(darkTheme = true) {
            MenuOverlayFrame(
                background = { DirectoryScreen(state = state, actions = FilesActions.Noop) },
            ) {
                DirectoryOverflowMenuItems(
                    sortBy = SortBy.NAME,
                    sortAscending = true,
                    viewMode = ViewMode.LIST,
                    showHidden = false,
                    canModifyHere = true,
                    isReadOnly = false,
                    actions = FilesActions.Noop,
                    onShowNewFolder = {},
                    onShowNewFile = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-overflow-menu-grid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95OverflowMenuGrid() {
        val state = sampleBrowseState(viewMode = ViewMode.GRID, showHidden = true)
        DynamicTheme(darkTheme = true) {
            MenuOverlayFrame(
                background = { DirectoryScreen(state = state, actions = FilesActions.Noop) },
            ) {
                DirectoryOverflowMenuItems(
                    sortBy = SortBy.DATE,
                    sortAscending = false,
                    viewMode = ViewMode.GRID,
                    showHidden = true,
                    canModifyHere = true,
                    isReadOnly = false,
                    actions = FilesActions.Noop,
                    onShowNewFolder = {},
                    onShowNewFile = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-selection-menu-file", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SelectionMenuFile() {
        val archive = file("$ROOT/backup-2026-07.zip", 48_301_772)
        val state =
            sampleBrowseState(
                selectedPaths = setOf(archive),
                hasIncomingUris = true,
            )
        DynamicTheme(darkTheme = true) {
            MenuOverlayFrame(
                background = { DirectoryScreen(state = state, actions = FilesActions.Noop) },
            ) {
                DirectorySelectionMenuItems(
                    selectedPaths = setOf(archive),
                    zipToUnzip = archive,
                    hasIncomingUris = true,
                    canModifyHere = true,
                    actions = FilesActions.Noop,
                    onRename = {},
                    onShowProperties = {},
                    onArchive = {},
                    onPickUnzipDestination = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-selection-menu-folder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97SelectionMenuFolder() {
        val folder = dir("$ROOT/Documents")
        val state = sampleBrowseState(selectedPaths = setOf(folder))
        DynamicTheme(darkTheme = true) {
            MenuOverlayFrame(
                background = { DirectoryScreen(state = state, actions = FilesActions.Noop) },
            ) {
                DirectorySelectionMenuItems(
                    selectedPaths = setOf(folder),
                    zipToUnzip = null,
                    hasIncomingUris = false,
                    canModifyHere = true,
                    actions = FilesActions.Noop,
                    onRename = {},
                    onShowProperties = {},
                    onArchive = {},
                    onPickUnzipDestination = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-trash-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98TrashEmpty() {
        DynamicTheme(darkTheme = true) {
            TrashScreen(
                state = TrashUiState(items = emptyList()),
                actions = FilesActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-folder-properties", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99FolderProperties() {
        DynamicTheme(darkTheme = true) {
            PropertiesDialog(
                item = dir("$ROOT/Documents"),
                onDismiss = {},
                initialContentsCount = 12,
            )
        }
    }

    @PreviewTest
    @Preview(name = "990-optimize-videos", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview990OptimizeVideos() {
        DynamicTheme(darkTheme = true) {
            OptimizeSpaceDialog(
                count = 2,
                kind = "VIDEOS",
                totalBytes = 128_000_000,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "991-optimize-audio", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview991OptimizeAudio() {
        DynamicTheme(darkTheme = true) {
            OptimizeSpaceDialog(
                count = 4,
                kind = "AUDIO",
                totalBytes = 42_000_000,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "992-text-editor-editing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview992TextEditorEditing() {
        DynamicTheme(darkTheme = true) {
            TextEditorLoadedContent(
                title = "trip-notes.txt",
                initialContent = "Packing list\n- Passport\n- Charger\n- Notebook",
                saveFailed = true,
                onSave = {},
                initialEditing = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "993-text-editor-load-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview993TextEditorLoadError() {
        DynamicTheme(darkTheme = true) {
            TextEditorLoadFailedScreen(title = "broken.txt")
        }
    }

    @PreviewTest
    @Preview(name = "994-saf-picker-open", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview994SafPickerOpen() {
        val receipts = file("$ROOT/Download/receipts-june.pdf", 184_320)
        val slides = file("$ROOT/Download/offsite-slides.pdf", 2_517_912)
        DynamicTheme(darkTheme = true) {
            DocumentPickerScreen(
                mode = PickerMode.OPEN,
                allowMultiple = true,
                currentPath = "$ROOT/Download",
                dirs = listOf(dir("$ROOT/Download/invoices")),
                visibleFiles = listOf(receipts, slides, file("$ROOT/Download/trip-notes.txt", 4_096)),
                selectedKeys = setOf("$ROOT/Download/receipts-june.pdf", "$ROOT/Download/offsite-slides.pdf"),
                createName = "",
                onCreateNameChange = {},
                onNavigateBack = {},
                onOpenDir = {},
                onPickFile = {},
                onUseFolder = {},
                onConfirmSelection = {},
                onCreate = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "995-saf-picker-create", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview995SafPickerCreate() {
        DynamicTheme(darkTheme = true) {
            DocumentPickerScreen(
                mode = PickerMode.CREATE,
                allowMultiple = false,
                currentPath = "$ROOT/Documents",
                dirs = listOf(dir("$ROOT/Documents/notes")),
                visibleFiles = listOf(file("$ROOT/Documents/reading-list.md", 12_408)),
                selectedKeys = emptySet(),
                createName = "trip-notes.txt",
                onCreateNameChange = {},
                onNavigateBack = {},
                onOpenDir = {},
                onPickFile = {},
                onUseFolder = {},
                onConfirmSelection = {},
                onCreate = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "996-saf-picker-tree", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview996SafPickerTree() {
        DynamicTheme(darkTheme = true) {
            DocumentPickerScreen(
                mode = PickerMode.TREE,
                allowMultiple = false,
                currentPath = "$ROOT/Documents",
                dirs = listOf(dir("$ROOT/Documents/invoices"), dir("$ROOT/Documents/notes")),
                visibleFiles = emptyList(),
                selectedKeys = emptySet(),
                createName = "",
                onCreateNameChange = {},
                onNavigateBack = {},
                onOpenDir = {},
                onPickFile = {},
                onUseFolder = {},
                onConfirmSelection = {},
                onCreate = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "997-archive-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview997ArchiveSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlayFrame(
                messages =
                    listOf(
                        stringResource(R.string.archiving_started),
                        stringResource(R.string.archive_failed),
                        stringResource(R.string.unzipping_started_to, "Downloads"),
                        stringResource(R.string.unzip_failed),
                        stringResource(R.string.unzip_too_large),
                        stringResource(R.string.zip_too_large_to_extract, "4.2 GB", "1.1 GB"),
                        stringResource(R.string.could_not_open_zip, "Invalid format"),
                        stringResource(R.string.zip_browse_only),
                    ),
            ) {
                DirectoryScreen(state = sampleBrowseState(), actions = FilesActions.Noop)
            }
        }
    }

    @PreviewTest
    @Preview(name = "998-file-op-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview998FileOpSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlayFrame(
                messages =
                    listOf(
                        pluralStringResource(R.plurals.copied_n, 3, 3),
                        pluralStringResource(R.plurals.cut_n, 2, 2),
                        stringResource(R.string.move_failed, "Permission denied"),
                        stringResource(R.string.create_failed),
                        stringResource(R.string.bookmark_added),
                        stringResource(R.string.files_saved),
                        stringResource(R.string.no_app_found_to_open_file),
                        stringResource(R.string.install_permission_needed),
                        stringResource(R.string.install_permission_denied),
                        stringResource(R.string.settings_unavailable),
                    ),
            ) {
                DirectoryScreen(state = sampleBrowseState(), actions = FilesActions.Noop)
            }
        }
    }

    @PreviewTest
    @Preview(name = "999-trash-optimize-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999TrashOptimizeSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlayFrame(
                messages =
                    listOf(
                        pluralStringResource(R.plurals.moved_to_trash, 2, 2),
                        pluralStringResource(R.plurals.restored_n, 2, 2),
                        pluralStringResource(R.plurals.deleted_forever_n, 2, 2),
                        stringResource(R.string.trash_request_failed),
                        stringResource(R.string.optimizing_started),
                        pluralStringResource(R.plurals.optimized_saved_n, 3, 3, "18 MB"),
                        stringResource(R.string.optimize_nothing_to_save),
                        stringResource(R.string.optimize_failed),
                    ),
            ) {
                TrashScreen(
                    state =
                        TrashUiState(
                            items = listOf(file("$ROOT/Download/receipts-june.pdf", 184_320)),
                        ),
                    actions = FilesActions.Noop,
                )
            }
        }
    }
}
