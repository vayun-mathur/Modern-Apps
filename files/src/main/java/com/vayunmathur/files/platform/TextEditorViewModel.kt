package com.vayunmathur.files.platform

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.files.intents.isAppPrivateFileUri
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val TAG_EDITOR = "TextEditor"

/** Largest text file [TextEditorViewModel.load] will read into memory (10 MiB). */
internal const val MAX_TEXT_EDITOR_BYTES = 10L * 1024 * 1024

/**
 * ViewModel for the standalone TextEditorActivity.
 *
 * Owns the asynchronous read/write of the file content. The composable continues to manage
 * its own [androidx.compose.foundation.text.input.TextFieldState] (cursor/selection) and the
 * edit/preview toggle UI flag, since those are pure UI state.
 */
class TextEditorViewModel(
    application: Application,
) : AndroidViewModel(application) {
    /** Last persisted file content; `null` while still loading. */
    private val _initialContent = MutableStateFlow<String?>(null)
    val initialContent: StateFlow<String?> = _initialContent.asStateFlow()

    /**
     * True when the last load failed. Kept separate from [initialContent]
     * because a failed load must not look like an empty file: presenting it
     * as one invites the user to type into the "empty" document and save
     * over the original, destroying it.
     */
    private val _loadFailed = MutableStateFlow(false)
    val loadFailed: StateFlow<Boolean> = _loadFailed.asStateFlow()

    /** True when the last save failed (nothing was written). */
    private val _saveFailed = MutableStateFlow(false)
    val saveFailed: StateFlow<Boolean> = _saveFailed.asStateFlow()

    private var loadedUri: Uri? = null
    private var loadJob: Job? = null
    private val saveMutex = Mutex()

    /** Loads [uri] only if it has not already been loaded into this ViewModel instance. */
    fun loadIfNeeded(uri: Uri) {
        if (loadedUri == uri && (_initialContent.value != null || loadJob?.isActive == true)) return
        load(uri)
    }

    fun load(uri: Uri) {
        val ctx = getApplication<Application>()
        loadedUri = uri
        loadJob?.cancel()
        _initialContent.value = null
        _loadFailed.value = false
        _saveFailed.value = false
        loadJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val text = readUriText(ctx, uri)
                    _loadFailed.value = false
                    _initialContent.value = text
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    onLoadError(e)
                } catch (e: SecurityException) {
                    onLoadError(e)
                } catch (e: IllegalArgumentException) {
                    onLoadError(e)
                } catch (e: IllegalStateException) {
                    onLoadError(e)
                } catch (e: UnsupportedOperationException) {
                    onLoadError(e)
                }
            }
    }

    fun save(
        uri: Uri,
        content: String,
    ) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            saveMutex.withLock {
                try {
                    writeUriText(ctx, uri, content)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    onSaveError(e)
                    return@withLock
                } catch (e: SecurityException) {
                    onSaveError(e)
                    return@withLock
                } catch (e: IllegalArgumentException) {
                    onSaveError(e)
                    return@withLock
                } catch (e: IllegalStateException) {
                    onSaveError(e)
                    return@withLock
                } catch (e: UnsupportedOperationException) {
                    onSaveError(e)
                    return@withLock
                }
                _saveFailed.value = false
                _initialContent.value = content
            }
        }
    }

    private fun onLoadError(e: Exception) {
        Log.error(TAG_EDITOR, "Failed to load text file", e)
        _loadFailed.value = true
        _initialContent.value = ""
    }

    private fun onSaveError(e: Exception) {
        Log.error(TAG_EDITOR, "Failed to save text file", e)
        _saveFailed.value = true
    }
}

private fun readUriText(
    ctx: Application,
    uri: Uri,
): String {
    if (isAppPrivateFileUri(ctx, uri)) {
        throw SecurityException("Refused app-private file URI")
    }
    return ctx.contentResolver.openInputStream(uri)?.use {
        readBoundedUtf8(it, MAX_TEXT_EDITOR_BYTES)
    } ?: throw IOException("Could not open $uri")
}

private fun writeUriText(
    ctx: Application,
    uri: Uri,
    content: String,
) {
    if (isAppPrivateFileUri(ctx, uri)) {
        throw SecurityException("Refused app-private file URI")
    }
    val filePath = uri.path
    if (uri.scheme == "file" && filePath != null) {
        saveFileAtomically(File(filePath), content)
    } else {
        saveContentUri(ctx, uri, content)
    }
}

/**
 * Atomic write-and-replace for local `file://` URIs so a write failure or crash
 * never truncates the original file on disk. Preserves symlinks by targeting the
 * resolved file.
 */
private fun saveFileAtomically(
    target: File,
    content: String,
) {
    val resolved = if (Files.isSymbolicLink(target.toPath())) target.canonicalFile else target
    val parent = resolved.parentFile ?: throw IOException("No parent directory for $resolved")
    if (!parent.exists()) parent.mkdirs()
    val tmp = Files.createTempFile(parent.toPath(), ".edit-", ".tmp").toFile()
    try {
        FileOutputStream(tmp).use { fos ->
            fos.write(content.toByteArray(Charsets.UTF_8))
            fos.flush()
            fos.fd.sync()
        }
        try {
            Files.move(
                tmp.toPath(),
                resolved.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: IOException) {
            Files.move(tmp.toPath(), resolved.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } catch (e: IOException) {
        runCatching { tmp.delete() }
        throw e
    }
}

private fun saveContentUri(
    ctx: Application,
    uri: Uri,
    content: String,
) {
    // Mode "wt" truncates before writing: on Android 10+, plain "w" leaves
    // trailing bytes behind when saving shorter text through SAF/MediaStore/file URIs.
    val out =
        try {
            ctx.contentResolver.openOutputStream(uri, "wt")
        } catch (_: IllegalArgumentException) {
            ctx.contentResolver.openOutputStream(uri, "rwt")
        } ?: throw IOException("Could not open $uri")
    out.use {
        it.writer().use { w -> w.write(content) }
    }
}

private fun readBoundedUtf8(
    input: InputStream,
    maxBytes: Long,
): String {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    val out = ByteArrayOutputStream()
    var total = 0L
    while (true) {
        val read = input.read(buffer)
        if (read == -1) break
        total += read
        if (total > maxBytes) {
            throw IOException("File exceeds maximum editable size")
        }
        out.write(buffer, 0, read)
    }
    return out.toString(Charsets.UTF_8.name())
}
