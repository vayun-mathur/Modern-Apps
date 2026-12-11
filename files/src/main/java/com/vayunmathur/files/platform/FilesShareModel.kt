package com.vayunmathur.files.platform

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.vayunmathur.files.R
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import com.vayunmathur.library.ui.R as UiR

private const val TAG_SHARE = "FilesShare"

/**
 * The clipboard (copy/cut/paste), share, archive, APK-install and open-with actions behind
 * [FilesViewModel], as a layer of the chain (see FilesCoreModel) so the ViewModel stays
 * under the function cap. The `FilesActions` overrides live here next to the state they
 * touch ([FilesCoreModel.clipboardState] and friends).
 */
abstract class FilesShareModel(
    application: Application,
    savedStateHandle: SavedStateHandle? = null,
) : FilesEditModel(application, savedStateHandle),
    ShareOpenActions,
    ArchiveActions,
    ClipboardActions,
    FeedbackActions {
    private val savingIncomingUris =
        java.util.concurrent.atomic
            .AtomicBoolean(false)

    // ---- Clipboard (copy/cut/paste) ----
    override fun copySelection() {
        if (isZipMode()) return
        val files = selectedPathsState.value.mapNotNull { it.realFile }
        if (files.isEmpty()) return
        clipboardState.value = files
        clipboardIsCutState.value = false
        selectedPathsState.value = emptySet()
        emit(getApplication<Application>().resources.getQuantityString(R.plurals.copied_n, files.size, files.size))
    }

    override fun cutSelection() {
        if (isZipMode()) return
        val files = selectedPathsState.value.mapNotNull { it.realFile }
        if (files.isEmpty()) return
        clipboardState.value = files
        clipboardIsCutState.value = true
        selectedPathsState.value = emptySet()
        emit(getApplication<Application>().resources.getQuantityString(R.plurals.cut_n, files.size, files.size))
    }

    override fun clearClipboard() {
        clipboardState.value = emptyList()
        clipboardIsCutState.value = false
    }

    override fun pasteHere() {
        if (isZipMode() || isCategoryMode()) return
        val sources = clipboardState.value
        if (sources.isEmpty()) return
        pasteSources(sources, currentDirectoryState.value, clipboardIsCutState.value)
    }

    private fun pasteSources(
        sources: List<File>,
        target: File,
        isCut: Boolean,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            var lastError: IOException? = null
            var lastSecurityError: SecurityException? = null
            // A cut source that was not actually moved (paste blocked or
            // failed) must stay on the clipboard: its file is untouched, so
            // clearing here would silently discard the user's cut and the
            // paste action would disappear, leaving no way to retry in a
            // valid folder. Only sources that were moved are dropped, and
            // a newer clipboard replaced mid-paste is never wiped.
            val moved = mutableSetOf<File>()
            sources.forEach { source ->
                try {
                    pasteOne(source, target, isCut)
                    moved.add(source)
                } catch (e: IOException) {
                    lastError = e
                } catch (e: SecurityException) {
                    lastSecurityError = e
                }
            }
            if (isCut && moved.isNotEmpty() && clipboardIsCutState.value) {
                val remaining = clipboardState.value.filterNot { it in moved }
                if (remaining.isEmpty()) {
                    clearClipboard()
                } else {
                    clipboardState.value = remaining
                    clipboardIsCutState.value = true
                }
            }
            loadDirectory()
            lastError?.let { emitMoveFailed(it) }
            lastSecurityError?.let { emitMoveFailedMessage(it.localizedMessage) }
        }
    }

    private fun pasteOne(
        source: File,
        target: File,
        isCut: Boolean,
    ) {
        if (!java.nio.file.Files
                .exists(source.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        ) {
            return
        }
        // Don't paste a folder into itself or a descendant (including via symlinks).
        if (target.isSameOrDescendantOf(source)) {
            throw IOException("Cannot paste a folder into itself")
        }
        if (isCut) {
            // Cutting and pasting into the source's own parent folder is an in-place
            // no-op — never rename the file to "name (1)" in its own folder.
            val srcParent = source.parentFile?.let { runCatching { it.canonicalFile }.getOrNull() }
            val dstCanon = runCatching { target.canonicalFile }.getOrNull()
            if (srcParent != null && srcParent == dstCanon) return
            source.atomicMoveTo(uniqueDestination(target, source.name))
        } else {
            source.copyTreeSafely(uniqueDestination(target, source.name))
        }
    }

    // ---- Share ----
    override fun shareSelection() {
        val ctx = getApplication<Application>()
        val files = selectedPathsState.value.filter { !it.isDirectory }.mapNotNull { it.realFile }
        if (files.isEmpty()) return
        val uris =
            try {
                ArrayList(
                    files.map {
                        FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", it)
                    },
                )
            } catch (e: IllegalArgumentException) {
                emitMoveFailed(e)
                return
            }
        val intent =
            if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = mimeFor(files.first())
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
            }.apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        selectedPathsState.value = emptySet()
        viewModelScope.launch {
            intentsFlow.emit(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    internal fun mimeFor(file: File): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT))
            ?: "*/*"

    // ---- Archive ----
    override fun archive(archiveName: String) {
        if (isZipMode() || isCategoryMode()) return
        // The dialog asks for a file name, not a path, and the archive must
        // not clobber an existing file (ZipWorker refuses that too): pick a
        // fresh "name (n).zip" on collision, like create and paste do.
        val baseName = sanitizedFileName(archiveName) ?: return
        val destFileName = if (baseName.endsWith(".zip", ignoreCase = true)) baseName else "$baseName.zip"
        val sources =
            selectedPathsState.value
                .mapNotNull { it.realFile?.absolutePath }
                .toTypedArray()
        if (sources.isEmpty()) return
        val targetDir = currentDirectoryState.value
        selectedPathsState.value = emptySet()
        viewModelScope.launch(Dispatchers.IO) {
            val destFile = uniqueDestination(targetDir, destFileName)
            enqueueZip(sources, destFile)
            emit(getApplication<Application>().getString(R.string.archiving_started))
        }
    }

    private fun enqueueZip(
        sources: Array<String>,
        destFile: File,
    ) {
        val zipWork =
            OneTimeWorkRequestBuilder<ZipWorker>()
                .setInputData(
                    workDataOf("source_paths" to sources, "dest_path" to destFile.absolutePath),
                ).build()
        WorkManager.getInstance(getApplication<Application>()).enqueue(zipWork)
    }

    override fun openZipFile(item: FileBrowserItem) {
        val file = item.realFile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            checkZipReadable(file)
        }
    }

    private suspend fun checkZipReadable(file: File) {
        try {
            java.util.zip
                .ZipFile(file)
                .use { _ -> }
            zipOpenedState.emit(file)
        } catch (e: IOException) {
            emitZipOpenFailed(e.localizedMessage)
        } catch (e: IllegalArgumentException) {
            emitZipOpenFailed(e.localizedMessage)
        } catch (e: SecurityException) {
            emitZipOpenFailed(e.localizedMessage)
        }
    }

    private fun emitZipOpenFailed(detail: String?) {
        val ctx = getApplication<Application>()
        val reason = detail?.takeIf { it.isNotBlank() } ?: ctx.getString(UiR.string.unknown)
        emit(ctx.getString(R.string.could_not_open_zip, reason))
    }

    // ---- Share URIs ----
    fun setIncomingUris(uris: List<Uri>) {
        incomingUrisState.value = uris
    }

    fun clearIncomingUris() {
        incomingUrisState.value = null
    }

    override fun saveIncomingUris() {
        if (isZipMode() || isCategoryMode()) return
        val uris = incomingUrisState.value ?: return
        if (!savingIncomingUris.compareAndSet(false, true)) return
        saveUris(uris, currentDirectoryState.value)
    }

    private fun saveUris(
        uris: List<Uri>,
        target: File,
    ) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            var lastError: IOException? = null
            var lastDetailError: String? = null
            try {
                uris.forEach { uri ->
                    try {
                        saveUriToPath(ctx, uri, target)
                    } catch (e: IOException) {
                        lastError = e
                    } catch (e: SecurityException) {
                        lastDetailError = e.localizedMessage
                    } catch (e: IllegalArgumentException) {
                        lastDetailError = e.localizedMessage
                    }
                }
                incomingUrisState.value = null
                loadDirectory()
                if (lastError != null) {
                    emitMoveFailed(lastError)
                } else if (lastDetailError != null) {
                    emitMoveFailedMessage(lastDetailError)
                } else {
                    snackbarMessagesFlow.emit(ctx.getString(R.string.files_saved))
                }
            } finally {
                savingIncomingUris.set(false)
            }
        }
    }

    // ---- APK install ----
    override fun installApk(item: FileBrowserItem) {
        val ctx = getApplication<Application>()
        if (isZipMode()) {
            emit(ctx.getString(R.string.zip_browse_only))
            return
        }
        val file = item.realFile ?: return
        if (ctx.packageManager.canRequestPackageInstalls()) {
            launchApkInstallFile(file)
        } else {
            pendingApkInstall = file
            emit(ctx.getString(R.string.install_permission_needed))
            installPermissionRequestsFlow.tryEmit(Unit)
        }
    }

    /** Called by the UI after returning from the "install unknown apps" settings screen. */
    override fun onApkInstallPermissionResult() {
        val ctx = getApplication<Application>()
        val file = pendingApkInstall ?: return
        pendingApkInstall = null
        if (ctx.packageManager.canRequestPackageInstalls()) {
            launchApkInstallFile(file)
        } else {
            emit(ctx.getString(R.string.install_permission_denied))
        }
    }

    private fun launchApkInstallFile(file: File) {
        val ctx = getApplication<Application>()
        val uri =
            try {
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            } catch (e: IllegalArgumentException) {
                emitMoveFailed(e)
                return
            }
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
        viewModelScope.launch { intentsFlow.emit(intent) }
    }

    // ---- Open with ----
    override fun openWith(item: FileBrowserItem) {
        val ctx = getApplication<Application>()
        val file = item.realFile ?: return
        val uri =
            try {
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            } catch (e: IllegalArgumentException) {
                emitMoveFailed(e)
                return
            }
        val view =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeFor(file))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        val chooser = Intent.createChooser(view, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        viewModelScope.launch { intentsFlow.emit(chooser) }
    }

    override fun openFile(item: FileBrowserItem) {
        val ctx = getApplication<Application>()
        if (isZipMode()) {
            emit(ctx.getString(R.string.zip_browse_only))
            return
        }
        val file = item.realFile ?: return
        val mimeType = mimeFor(file)
        val uri =
            try {
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            } catch (e: IllegalArgumentException) {
                emitMoveFailed(e)
                return
            }
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            }
        viewModelScope.launch { intentsFlow.emit(intent) }
    }

    override fun showMessage(message: String) {
        emit(message)
    }
}

/** Largest shared file [saveUriToPath] will copy in (100 MB). */
internal const val MAX_INCOMING_FILE_BYTES = 100L * 1024 * 1024

/** Copies a shared content [Uri] into [targetDir] under its display name. */
internal fun saveUriToPath(
    context: Context,
    uri: Uri,
    targetDir: File,
) {
    // The display name is supplied by the sending app's provider, so it must
    // never be treated as a path, and an existing file here must not be
    // truncated: sanitize to a plain name and pick a fresh destination.
    val name =
        sanitizedFileName(getSharedFileName(context, uri))
            ?: "shared_file_${System.currentTimeMillis()}"
    // Size pre-check: a provider that declares its size lets us refuse an
    // oversized share before writing anything. Providers may lie or omit
    // the size, so the copy below enforces the same cap while streaming.
    val declared = declaredSharedSize(context, uri)
    if (declared != null && declared > MAX_INCOMING_FILE_BYTES) {
        throw IOException("Shared file is too large (over 100 MB): $name")
    }
    val targetFile = uniqueDestination(targetDir, name)
    val input =
        context.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open shared file: $uri")
    input.use { streamBoundedToNewFile(it, targetFile, name) }
}

private fun streamBoundedToNewFile(
    input: InputStream,
    targetFile: File,
    name: String,
) {
    var created = false
    var completed = false
    try {
        val out =
            java.nio.file.Files.newOutputStream(
                targetFile.toPath(),
                java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE,
            )
        created = true
        out.use { stream -> copyWithLimit(input, stream, name) }
        completed = true
    } finally {
        // Never leave a truncated or oversized partial copy behind, and never
        // delete a pre-existing file if CREATE_NEW refused a concurrent race.
        if (created && !completed) targetFile.delete()
    }
}

private fun copyWithLimit(
    input: InputStream,
    stream: java.io.OutputStream,
    name: String,
) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var copied = 0L
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        copied += read
        if (copied > MAX_INCOMING_FILE_BYTES) {
            throw IOException("Shared file is too large (over 100 MB): $name")
        }
        stream.write(buffer, 0, read)
    }
}

/** Declared size of a shared [Uri] from its provider, or null when unknown. */
private fun declaredSharedSize(
    context: Context,
    uri: Uri,
): Long? {
    if (uri.scheme != "content") return null
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index != -1 && cursor.moveToFirst()) cursor.getLong(index).takeIf { it >= 0 } else null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: SecurityException) {
        Log.debug(TAG_SHARE, "Size query denied for shared URI", e)
        null
    } catch (e: IllegalArgumentException) {
        Log.debug(TAG_SHARE, "Size query rejected for shared URI", e)
        null
    } catch (e: UnsupportedOperationException) {
        Log.debug(TAG_SHARE, "Size query unsupported for shared URI", e)
        null
    } catch (e: IllegalStateException) {
        Log.debug(TAG_SHARE, "Size query unavailable for shared URI", e)
        null
    }
}

/** Display name for a shared [Uri]: the provider's name when set, else the last path segment. */
private fun getSharedFileName(
    context: Context,
    uri: Uri,
): String? {
    if (uri.scheme == "content") {
        queryDisplayName(context, uri)?.let { return it }
    }
    return uri.path?.substringAfterLast('/')
}

private fun queryDisplayName(
    context: Context,
    uri: Uri,
): String? =
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex != -1 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
        }
    } catch (e: SecurityException) {
        Log.debug(TAG_SHARE, "Display name query denied for shared URI", e)
        null
    } catch (e: IllegalArgumentException) {
        Log.debug(TAG_SHARE, "Display name query rejected for shared URI", e)
        null
    }
