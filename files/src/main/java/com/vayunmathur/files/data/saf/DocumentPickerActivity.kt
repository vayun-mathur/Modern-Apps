package com.vayunmathur.files.data.saf

import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.files.R
import com.vayunmathur.files.intents.DocumentPickerIntentContract
import com.vayunmathur.files.intents.PickerMode
import com.vayunmathur.files.platform.FileBrowserItem
import com.vayunmathur.files.platform.FilesViewModel
import com.vayunmathur.files.platform.sanitizedFileName
import com.vayunmathur.files.platform.uniqueDestination
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconFile
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG_PICKER = "DocumentPicker"
private val PICKER_MAX_WIDTH = 840.dp

/**
 * The system Storage Access Framework picker, standing in for DocumentsUI when Files is the
 * privileged system documents UI (MAOS). Reuses [FilesViewModel] for browsing and returns
 * ExternalStorageProvider-backed URIs (see [StorageUris]) so results are queryable and, when
 * privileged, persistable.
 *
 * Handles OPEN_DOCUMENT, GET_CONTENT, OPEN_DOCUMENT_TREE and CREATE_DOCUMENT. The component is
 * disabled on non-privileged installs (see MainActivity), so this never runs there.
 */
class DocumentPickerActivity : ComponentActivity() {
    private val vm: FilesViewModel by viewModels()

    private lateinit var mode: PickerMode
    private var allowMultiple = false
    private var mimeFilters: List<String> = emptyList()
    private var initialName: String = "untitled"
    private var isCreating = false

    /** True when Files holds MANAGE_DOCUMENTS, i.e. it is the system documents UI. */
    private val privileged: Boolean
        get() =
            checkSelfPermission(android.Manifest.permission.MANAGE_DOCUMENTS) ==
                PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        vm.refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val request = DocumentPickerIntentContract.parse(intent)
        if (request == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        mode = request.mode
        allowMultiple = request.allowMultiple
        mimeFilters = request.mimeFilters
        initialName = request.initialName

        enableEdgeToEdge()
        setContent { DynamicTheme { PickerRoot() } }
    }

    @Composable
    private fun PickerRoot() {
        val granted by vm.isFilesGranted.collectAsState()
        var savedDirPath by rememberSaveable { mutableStateOf<String?>(null) }

        LaunchedEffect(granted) {
            if (!granted) return@LaunchedEffect
            val target =
                savedDirPath?.let { path ->
                    withContext(Dispatchers.IO) { File(path).takeIf { it.isDirectory } }
                }
            if (target != null) {
                vm.navigateTo(target)
            } else {
                vm.openInternalStorage()
            }
        }
        if (!granted) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.grant_all_files_access),
                    textAlign = TextAlign.Center,
                )
            }
            return
        }
        PickerContent(onDirectoryChanged = { savedDirPath = it.absolutePath })
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun PickerContent(onDirectoryChanged: (File) -> Unit) {
        val currentDir by vm.currentDirectory.collectAsState()
        val entries by vm.entries.collectAsState()
        val (dirs, files) = entries
        val root = vm.rootDirectory

        LaunchedEffect(currentDir) {
            onDirectoryChanged(currentDir)
        }

        val visibleFiles =
            remember(files, mode) {
                if (mode == PickerMode.TREE) {
                    emptyList()
                } else {
                    files.filter { it.realFile?.let { f -> StorageUris.matchesMime(f, mimeFilters) } == true }
                }
            }

        var selectedPaths by rememberSaveable { mutableStateOf(emptyList<String>()) }
        val selectedKeySet = remember(selectedPaths) { selectedPaths.toSet() }
        var createName by rememberSaveable(initialName) { mutableStateOf(initialName) }

        val atRoot = currentDir.absolutePath == root.absolutePath

        fun navUp() {
            if (atRoot) cancel() else vm.navigateTo(currentDir.parentFile ?: root)
        }
        BackHandler { navUp() }

        DocumentPickerScreen(
            mode = mode,
            allowMultiple = allowMultiple,
            currentPath = currentDir.absolutePath,
            dirs = dirs,
            visibleFiles = visibleFiles,
            selectedKeys = selectedKeySet,
            createName = createName,
            onCreateNameChange = { createName = it },
            onNavigateBack = { navUp() },
            onOpenDir = { dir -> dir.realFile?.let { vm.navigateTo(it) } },
            onPickFile = { file ->
                if (mode == PickerMode.CREATE) {
                    createName = file.name
                } else {
                    selectedPaths = toggleOrReturnFile(file, selectedPaths)
                }
            },
            onUseFolder = { returnTree(currentDir) },
            onConfirmSelection = { returnFiles(selectedPaths.map(::File)) },
            onCreate = { createAndReturn(currentDir, createName) },
            onCancel = { cancel() },
        )
    }

    private fun toggleOrReturnFile(
        file: FileBrowserItem,
        selectedPaths: List<String>,
    ): List<String> {
        val target = file.realFile ?: return selectedPaths
        if (!allowMultiple) {
            returnFiles(listOf(target))
            return selectedPaths
        }
        val path = target.absolutePath
        return if (path in selectedPaths) selectedPaths - path else selectedPaths + path
    }

    // ---- Result plumbing ----

    private fun uriForFile(file: File): Uri? {
        val providerUri = if (privileged) StorageUris.documentUriFor(this, file) else null
        return providerUri ?: runCatching { StorageUris.fileProviderUriFor(this, file) }
            .onFailure { Log.status(TAG_PICKER, "Could not build picker URI for ${file.name}", it) }
            .getOrNull()
    }

    private fun returnFiles(fileList: List<File>) {
        val uris = fileList.mapNotNull { uriForFile(it) }
        if (uris.isEmpty()) {
            cancel()
            return
        }
        val persistable = privileged && mode != PickerMode.GET_CONTENT
        // ACTION_OPEN_DOCUMENT grants read/write access per Android SAF contract so
        // callers (e.g. document editors) can save edits back; GET_CONTENT is read-only.
        finishWithResult(uris, write = mode == PickerMode.OPEN, persistable = persistable)
    }

    private fun returnTree(dir: File) {
        val uri = if (privileged) StorageUris.treeUriFor(this, dir) else null
        if (uri == null) {
            cancel()
            return
        }
        finishWithResult(listOf(uri), write = true, persistable = privileged)
    }

    private fun createAndReturn(
        dir: File,
        rawName: String,
    ) {
        if (isCreating) return
        // The initial name comes from the calling app (EXTRA_TITLE) and is
        // only user-editable text, so it must never act as a path: reduce it
        // to a plain file name inside the folder the user actually picked.
        val name = sanitizedFileName(rawName) ?: return
        isCreating = true
        lifecycleScope.launch {
            try {
                val file =
                    withContext(Dispatchers.IO) {
                        val target = uniqueDestination(dir, name)
                        val created =
                            runCatching { target.createNewFile() }
                                .onFailure { Log.status(TAG_PICKER, "Could not create document ${target.name}", it) }
                                .getOrDefault(false)
                        target.takeIf { created }
                    }
                if (file == null) {
                    cancel()
                    return@launch
                }
                val uri = uriForFile(file)
                if (uri == null) {
                    withContext(Dispatchers.IO) { runCatching { file.delete() } }
                    cancel()
                    return@launch
                }
                finishWithResult(listOf(uri), write = true, persistable = privileged)
            } finally {
                isCreating = false
            }
        }
    }

    private fun finishWithResult(
        uris: List<Uri>,
        write: Boolean,
        persistable: Boolean,
    ) {
        val result = Intent()
        var flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (write) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (persistable) flags = flags or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        if (uris.size == 1) {
            result.data = uris[0]
        } else {
            val clip = ClipData.newUri(contentResolver, "files", uris[0])
            for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
            result.clipData = clip
        }
        result.addFlags(flags)
        setResult(RESULT_OK, result)
        finish()
    }

    private fun cancel() {
        setResult(RESULT_CANCELED)
        finish()
    }
}

/** Stateless SAF picker UI shared by [DocumentPickerActivity] and screenshot previews. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DocumentPickerScreen(
    mode: PickerMode,
    allowMultiple: Boolean,
    currentPath: String,
    dirs: List<FileBrowserItem>,
    visibleFiles: List<FileBrowserItem>,
    selectedKeys: Set<String>,
    createName: String,
    onCreateNameChange: (String) -> Unit,
    onNavigateBack: () -> Unit,
    onOpenDir: (FileBrowserItem) -> Unit,
    onPickFile: (FileBrowserItem) -> Unit,
    onUseFolder: () -> Unit,
    onConfirmSelection: () -> Unit,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
) {
    AppScaffold(
        title = pickerTitleFor(mode),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = PICKER_MAX_WIDTH,
        ) {
            Column(Modifier.fillMaxSize()) {
                PickerPathHeader(currentPath)
                HorizontalDivider()

                PickerEntries(
                    dirs = dirs,
                    visibleFiles = visibleFiles,
                    selectedKeys = selectedKeys,
                    onOpenDir = onOpenDir,
                    onPickFile = onPickFile,
                )

                PickerBottomBar(
                    mode = mode,
                    allowMultiple = allowMultiple,
                    selectedCount = selectedKeys.size,
                    createName = createName,
                    onCreateNameChange = onCreateNameChange,
                    onUseFolder = onUseFolder,
                    onConfirmSelection = onConfirmSelection,
                    onCreate = onCreate,
                    onCancel = onCancel,
                )
            }
        }
    }
}

@Composable
private fun PickerPathHeader(path: String) {
    Text(
        text = path,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.outline,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun ColumnScope.PickerEntries(
    dirs: List<FileBrowserItem>,
    visibleFiles: List<FileBrowserItem>,
    selectedKeys: Set<String>,
    onOpenDir: (FileBrowserItem) -> Unit,
    onPickFile: (FileBrowserItem) -> Unit,
) {
    if (dirs.isEmpty() && visibleFiles.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.no_files),
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
        )
        return
    }
    LazyColumn(
        Modifier
            .weight(1f)
            .fillMaxWidth(),
    ) {
        items(dirs, key = { "d:" + it.key }) { dir ->
            PickerRow(
                item = dir,
                checked = false,
                onClick = { onOpenDir(dir) },
            )
            PickerDivider()
        }
        items(visibleFiles, key = { "f:" + it.key }) { file ->
            val path = file.realFile?.absolutePath
            PickerRow(
                item = file,
                checked = path != null && path in selectedKeys,
                onClick = { onPickFile(file) },
            )
            PickerDivider()
        }
    }
}

@Composable
private fun PickerDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun PickerRow(
    item: FileBrowserItem,
    checked: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { selected = checked }
            .clickable(onClick = onClick),
    ) {
        ListItem(
            content = {
                Text(
                    item.name.ifEmpty { "/" },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingContent = { if (item.isDirectory) IconFolder() else IconFile() },
            trailingContent = { if (checked) IconCheck() },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun PickerBottomBar(
    mode: PickerMode,
    allowMultiple: Boolean,
    selectedCount: Int,
    createName: String,
    onCreateNameChange: (String) -> Unit,
    onUseFolder: () -> Unit,
    onConfirmSelection: () -> Unit,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
) {
    // A single tap already returns in single-open mode, so no confirm bar is needed there.
    val needsBar = mode == PickerMode.TREE || mode == PickerMode.CREATE || allowMultiple
    if (!needsBar) return
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (mode) {
                PickerMode.CREATE ->
                    CreateBar(
                        createName = createName,
                        onCreateNameChange = onCreateNameChange,
                        onCreate = onCreate,
                    )
                PickerMode.TREE ->
                    TreeBar(
                        onUseFolder = onUseFolder,
                        onCancel = onCancel,
                    )
                else ->
                    SelectBar(
                        selectedCount = selectedCount,
                        onConfirmSelection = onConfirmSelection,
                        onCancel = onCancel,
                    )
            }
        }
    }
}

@Composable
private fun RowScope.CreateBar(
    createName: String,
    onCreateNameChange: (String) -> Unit,
    onCreate: () -> Unit,
) {
    TextField(
        value = createName,
        onValueChange = onCreateNameChange,
        label = { Text(stringResource(R.string.file_name_label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (createName.isNotBlank()) onCreate() }),
        modifier = Modifier.weight(1f),
    )
    Button(onClick = onCreate, enabled = createName.isNotBlank()) {
        Text(stringResource(R.string.save))
    }
}

@Composable
private fun RowScope.TreeBar(
    onUseFolder: () -> Unit,
    onCancel: () -> Unit,
) {
    CancelButton(onCancel)
    Box(Modifier.weight(1f))
    Button(onClick = onUseFolder) { Text(stringResource(R.string.saf_use_this_folder)) }
}

@Composable
private fun RowScope.SelectBar(
    selectedCount: Int,
    onConfirmSelection: () -> Unit,
    onCancel: () -> Unit,
) {
    CancelButton(onCancel)
    Box(Modifier.weight(1f))
    Button(onClick = onConfirmSelection, enabled = selectedCount > 0) {
        Text(stringResource(R.string.saf_select_count, selectedCount))
    }
}

@Composable
private fun RowScope.CancelButton(onCancel: () -> Unit) {
    TextButton(onClick = onCancel) {
        Text(stringResource(R.string.cancel))
    }
}

@Composable
private fun pickerTitleFor(mode: PickerMode): String =
    stringResource(
        when (mode) {
            PickerMode.CREATE -> R.string.saf_title_create
            PickerMode.TREE -> R.string.saf_title_tree
            else -> R.string.saf_title_open
        },
    )
