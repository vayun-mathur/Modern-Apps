@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.web.platform

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import com.vayunmathur.web.domain.FilePickerAcceptTypes
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid

/** Pure descriptor of a File System Access handle returned to JS. */
@Serializable
data class FsHandleDescriptor(
    val handleId: String,
    val kind: String, // "file" or "directory"
    val name: String,
)

/** Snapshot of a file returned by `FileSystemFileHandle.getFile()`. */
@Serializable
data class FsFileSnapshot(
    val name: String,
    val type: String,
    val lastModified: Long,
    val dataBase64: String,
)

/** Parameters passed from JS `showOpenFilePicker(options)`. */
@Serializable
data class FsOpenPickerOptions(
    val multiple: Boolean = false,
    val acceptTypes: List<String> = emptyList(),
)

/** Parameters passed from JS `showSaveFilePicker(options)`. */
@Serializable
data class FsSavePickerOptions(
    val suggestedName: String = "untitled",
    val acceptTypes: List<String> = emptyList(),
)

/** Abstraction over SAF ActivityResult launches for testability. */
interface WebSafLauncher {
    suspend fun openFiles(request: FilePickerRequest): List<Uri>?
    suspend fun createFile(suggestedName: String, mimeType: String): Uri?
    suspend fun openDirectory(): Uri?
}

/**
 * Implements the W3C File System Access API (`showOpenFilePicker`, `showSaveFilePicker`,
 * `showDirectoryPicker`, `FileSystemFileHandle`, `FileSystemDirectoryHandle`, and
 * `FileSystemWritableFileStream`) over Android Storage Access Framework (`DocumentsContract`).
 *
 * All handles are bound strictly to the requesting `origin` and cleared on navigation or disposal.
 */
internal class FileSystemAccessBridge(
    private val context: Context,
    private val safLauncher: WebSafLauncher,
) {
    private val resolver: ContentResolver = context.contentResolver

    private data class HandleEntry(
        val id: String,
        val origin: String,
        val kind: String,
        val name: String,
        val uri: Uri,
        val treeUri: Uri? = null,
    )

    private class WritableBuffer(
        val handleId: String,
        val origin: String,
        var bytes: ByteArray,
        var cursor: Int = 0,
    )

    private val handles = ConcurrentHashMap<String, HandleEntry>()
    private val writables = ConcurrentHashMap<String, WritableBuffer>()

    fun clearAll() {
        handles.clear()
        writables.clear()
    }

    fun handleCount(): Int = handles.size

    suspend fun showOpenFilePicker(origin: String, options: FsOpenPickerOptions): List<FsHandleDescriptor> {
        val (primary, extras) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(
            acceptTypes = options.acceptTypes.toTypedArray(),
            extensionLookup = { ext -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) },
        )
        val uris = safLauncher.openFiles(
            FilePickerRequest(
                primaryMimeType = primary,
                extraMimeTypes = extras,
                allowMultiple = options.multiple,
            ),
        )
        if (uris.isNullOrEmpty()) {
            throw WebUsbException("AbortError", "The user aborted a request.")
        }
        return uris.map { uri ->
            registerHandle(origin, "file", queryDisplayName(uri), uri, treeUri = null)
        }
    }

    suspend fun showSaveFilePicker(origin: String, options: FsSavePickerOptions): FsHandleDescriptor {
        val (primary, _) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(
            acceptTypes = options.acceptTypes.toTypedArray(),
            extensionLookup = { ext -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) },
        )
        val safeName = BrowserUtils.sanitizeDownloadFileName(options.suggestedName.ifBlank { "untitled" })
        val uri = safLauncher.createFile(safeName, primary)
            ?: throw WebUsbException("AbortError", "The user aborted a request.")
        return registerHandle(origin, "file", queryDisplayName(uri).ifBlank { safeName }, uri, treeUri = null)
    }

    suspend fun showDirectoryPicker(origin: String): FsHandleDescriptor {
        val treeUri = safLauncher.openDirectory()
            ?: throw WebUsbException("AbortError", "The user aborted a request.")
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val name = queryDisplayName(dirUri).ifBlank { docId.substringAfterLast('/') }
        return registerHandle(origin, "directory", name, dirUri, treeUri = treeUri)
    }

    fun getFile(origin: String, handleId: String): FsFileSnapshot {
        val entry = requireHandle(origin, handleId, expectedKind = "file")
        val bytes = resolver.openInputStream(entry.uri)?.use { it.readBytes() }
            ?: throw WebUsbException("NotReadableError", "Unable to read file")
        val mime = resolver.getType(entry.uri).orEmpty()
        val lastMod = queryLastModified(entry.uri)
        return FsFileSnapshot(
            name = queryDisplayName(entry.uri).ifBlank { entry.name },
            type = mime,
            lastModified = lastMod,
            dataBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
        )
    }

    fun createWritable(origin: String, handleId: String, keepExistingData: Boolean): String {
        val entry = requireHandle(origin, handleId, expectedKind = "file")
        val initial = if (keepExistingData) {
            runCatching { resolver.openInputStream(entry.uri)?.use { it.readBytes() } }.getOrNull() ?: ByteArray(0)
        } else {
            ByteArray(0)
        }
        val streamId = Uuid.random().toString()
        writables[streamId] = WritableBuffer(handleId = handleId, origin = origin, bytes = initial, cursor = 0)
        return streamId
    }

    fun writeChunk(origin: String, streamId: String, data: ByteArray, position: Int?) {
        val buf = requireWritable(origin, streamId)
        synchronized(buf) {
            val pos = (position ?: buf.cursor).coerceAtLeast(0)
            val needed = pos + data.size
            if (needed > buf.bytes.size) {
                buf.bytes = buf.bytes.copyOf(needed)
            }
            data.copyInto(buf.bytes, destinationOffset = pos)
            buf.cursor = pos + data.size
        }
    }

    fun seekWritable(origin: String, streamId: String, position: Int) {
        if (position < 0) throw WebUsbException("TypeError", "Seek position must be non-negative")
        val buf = requireWritable(origin, streamId)
        synchronized(buf) { buf.cursor = position }
    }

    fun truncateWritable(origin: String, streamId: String, size: Int) {
        if (size < 0) throw WebUsbException("TypeError", "Truncate size must be non-negative")
        val buf = requireWritable(origin, streamId)
        synchronized(buf) {
            buf.bytes = buf.bytes.copyOf(size)
            if (buf.cursor > size) buf.cursor = size
        }
    }

    fun closeWritable(origin: String, streamId: String) {
        val buf = writables.remove(streamId)
            ?: throw WebUsbException("InvalidStateError", "Writable stream is closed")
        if (buf.origin != origin) throw WebUsbException("SecurityError", "Origin mismatch")
        val entry = requireHandle(origin, buf.handleId, expectedKind = "file")
        val data = synchronized(buf) { buf.bytes }
        val out = resolver.openOutputStream(entry.uri, "wt")
            ?: resolver.openOutputStream(entry.uri)
            ?: throw WebUsbException("NoModificationAllowedError", "Unable to open file for writing")
        out.use { it.write(data) }
    }

    fun abortWritable(origin: String, streamId: String) {
        val buf = writables[streamId] ?: return
        if (buf.origin == origin) writables.remove(streamId)
    }

    fun listDirectory(origin: String, handleId: String): List<FsHandleDescriptor> {
        val dir = requireHandle(origin, handleId, expectedKind = "directory")
        val treeUri = dir.treeUri ?: throw WebUsbException("InvalidStateError", "Directory has no SAF tree URI")
        val parentDocId = DocumentsContract.getDocumentId(dir.uri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val out = mutableListOf<FsHandleDescriptor>()
        resolver.query(childrenUri, projection, null, null, null)?.use { c ->
            val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (c.moveToNext()) {
                val childDocId = if (idIdx >= 0) c.getString(idIdx) else continue
                val childName = (if (nameIdx >= 0) c.getString(nameIdx) else null).orEmpty()
                val mime = (if (mimeIdx >= 0) c.getString(mimeIdx) else null).orEmpty()
                val kind = if (mime == DocumentsContract.Document.MIME_TYPE_DIR) "directory" else "file"
                val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childDocId)
                out += registerHandle(origin, kind, childName, childUri, treeUri = treeUri)
            }
        }
        return out
    }

    fun getChildHandle(
        origin: String,
        dirHandleId: String,
        name: String,
        expectedKind: String,
        create: Boolean,
    ): FsHandleDescriptor {
        validateEntryName(name)
        val dir = requireHandle(origin, dirHandleId, expectedKind = "directory")
        val existing = listDirectory(origin, dirHandleId).firstOrNull { it.name == name }
        if (existing != null) {
            if (existing.kind != expectedKind) {
                throw WebUsbException("TypeMismatchError", "Entry '$name' is a ${existing.kind}, not a $expectedKind")
            }
            return existing
        }
        if (!create) {
            throw WebUsbException("NotFoundError", "Entry '$name' not found")
        }
        val treeUri = dir.treeUri ?: throw WebUsbException("InvalidStateError", "Directory has no SAF tree URI")
        val mime = if (expectedKind == "directory") {
            DocumentsContract.Document.MIME_TYPE_DIR
        } else {
            val ext = name.substringAfterLast('.', "").lowercase()
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
        val createdUri = DocumentsContract.createDocument(resolver, dir.uri, mime, name)
            ?: throw WebUsbException("NoModificationAllowedError", "Unable to create '$name'")
        return registerHandle(origin, expectedKind, name, createdUri, treeUri = treeUri)
    }

    fun removeEntry(origin: String, dirHandleId: String, name: String) {
        validateEntryName(name)
        requireHandle(origin, dirHandleId, expectedKind = "directory")
        val target = listDirectory(origin, dirHandleId).firstOrNull { it.name == name }
            ?: throw WebUsbException("NotFoundError", "Entry '$name' not found")
        val entry = handles[target.handleId]
            ?: throw WebUsbException("NotFoundError", "Entry '$name' not found")
        val deleted = runCatching { DocumentsContract.deleteDocument(resolver, entry.uri) }.getOrDefault(false)
        if (!deleted) {
            throw WebUsbException("NoModificationAllowedError", "Unable to remove '$name'")
        }
        handles.remove(target.handleId)
    }

    fun isSameEntry(origin: String, firstId: String, secondId: String): Boolean {
        val a = handles[firstId]?.takeIf { it.origin == origin } ?: return false
        val b = handles[secondId]?.takeIf { it.origin == origin } ?: return false
        return a.uri == b.uri
    }

    private fun registerHandle(
        origin: String,
        kind: String,
        name: String,
        uri: Uri,
        treeUri: Uri?,
    ): FsHandleDescriptor {
        val existing = handles.values.firstOrNull { it.origin == origin && it.uri == uri && it.kind == kind }
        if (existing != null) {
            return FsHandleDescriptor(existing.id, existing.kind, existing.name)
        }
        val id = Uuid.random().toString()
        handles[id] = HandleEntry(id, origin, kind, name, uri, treeUri)
        return FsHandleDescriptor(id, kind, name)
    }

    private fun requireHandle(origin: String, handleId: String, expectedKind: String): HandleEntry {
        val entry = handles[handleId]
            ?: throw WebUsbException("NotFoundError", "File system handle no longer valid")
        if (entry.origin != origin) throw WebUsbException("SecurityError", "Handle belongs to a different origin")
        if (entry.kind != expectedKind) throw WebUsbException("TypeMismatchError", "Handle is not a $expectedKind")
        return entry
    }

    private fun requireWritable(origin: String, streamId: String): WritableBuffer {
        val buf = writables[streamId]
            ?: throw WebUsbException("InvalidStateError", "Writable stream is closed")
        if (buf.origin != origin) throw WebUsbException("SecurityError", "Origin mismatch")
        return buf
    }

    private fun validateEntryName(name: String) {
        if (name.isBlank() || name == "." || name == ".." || name.contains('/') || name.contains('\\')) {
            throw WebUsbException("TypeError", "Invalid entry name: $name")
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        val fallback = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull() ?: fallback
    }

    private fun queryLastModified(uri: Uri): Long = runCatching {
        resolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
            null,
            null,
            null,
        )?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }.getOrNull() ?: 0L
}
