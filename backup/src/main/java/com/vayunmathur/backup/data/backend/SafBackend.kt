package com.vayunmathur.backup.data.backend

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong

/**
 * [BackupBackend] over a Storage Access Framework document tree — a user-chosen
 * folder on internal storage, a USB drive, or an SD card, picked via
 * `ACTION_OPEN_DOCUMENT_TREE` and persisted with a takePersistableUriPermission
 * grant. Paths map to a directory/file hierarchy under the tree, addressed through
 * [DocumentsContract] (no androidx.documentfile dependency).
 *
 * Writes are staged: the new blob is written to a hidden sibling staging file
 * and only then replaces the previous blob (rename, with a copy fallback for
 * providers without rename support). A writer that fails midway — a media
 * stream dying during encryption, a full disk — therefore leaves the previous
 * good blob intact instead of a truncated file the manifest still points at.
 */
class SafBackend(
    private val context: Context,
    private val treeUri: Uri,
) : BackupBackend {

    private val resolver get() = context.contentResolver
    private val rootDocId get() = DocumentsContract.getTreeDocumentId(treeUri)
    private val ioMutex = Mutex()

    override val displayName: String
        get() = treeUri.lastPathSegment?.substringAfterLast(':')?.ifEmpty { "SAF folder" } ?: "SAF folder"

    override suspend fun ensureDir(path: String) = withContext(Dispatchers.IO) {
        val segs = segments(path)
        ioMutex.withLock {
            resolveDir(segs, create = true) ?: throw IOException("cannot create dir: $path")
        }
        Unit
    }

    override suspend fun write(path: String, writer: suspend (OutputStream) -> Unit) =
        withContext(Dispatchers.IO) {
            val segments = segments(path)
            if (segments.isEmpty()) throw IOException("cannot write to empty path")
            val name = segments.last()
            val (parent, stagingUri, stagingDocId) = createStagingDoc(segments.dropLast(1), name, path)
            runCatching {
                val out = openOutput(stagingUri) ?: throw IOException("cannot open for write: $path")
                out.use { writer(it) }
            }.onFailure {
                runCatching { DocumentsContract.deleteDocument(resolver, docUri(stagingDocId)) }
            }.getOrThrow()
            ioMutex.withLock { commitStaged(parent, name, stagingDocId, path) }
        }

    private suspend fun createStagingDoc(
        parentSegments: List<String>,
        name: String,
        path: String,
    ): Triple<String, Uri, String> = ioMutex.withLock {
        val parent = resolveDir(parentSegments, create = true)
            ?: throw IOException("cannot create parent of: $path")
        // Stage into a unique hidden sibling: opening the destination with "wt"
        // truncates it before the writer runs, so a mid-write failure would
        // destroy the previous good blob, and a unique name keeps concurrent
        // writers from clobbering each other's in-progress staging file.
        val stagingUri = DocumentsContract.createDocument(
            resolver, docUri(parent), MIME_OCTET, stagingName(name),
        ) ?: throw IOException("cannot create file: $path")
        Triple(parent, stagingUri, DocumentsContract.getDocumentId(stagingUri))
    }

    /** Replaces [name] under [parent] with the fully written staging file. */
    private fun commitStaged(parent: String, name: String, stagingDocId: String, path: String) {
        val existing = findChild(parent, name)
        if (existing != null && existing.isDir) {
            runCatching { DocumentsContract.deleteDocument(resolver, docUri(stagingDocId)) }
            throw IOException("cannot overwrite directory: $path")
        }
        if (tryRenameIntoPlace(existing, name, stagingDocId)) return
        // Provider cannot rename (or refuses this name): the staged blob is
        // complete, so copy it over the destination and drop staging.
        copyStagedFallback(parent, name, stagingDocId, path)
    }

    private fun tryRenameIntoPlace(existing: Child?, name: String, stagingDocId: String): Boolean {
        if (existing == null) {
            return runCatching {
                DocumentsContract.renameDocument(resolver, docUri(stagingDocId), name)
            }.getOrNull() != null
        }
        // Move the previous blob aside first so we verify rename works before
        // freeing [name]; if the second rename fails we restore it intact.
        val movedOld = runCatching {
            DocumentsContract.renameDocument(resolver, docUri(existing.docId), stagingName("$name-prev"))
        }.getOrNull() ?: return false
        val backupDocId = DocumentsContract.getDocumentId(movedOld)
        val renamed = runCatching {
            DocumentsContract.renameDocument(resolver, docUri(stagingDocId), name)
        }.getOrNull()
        if (renamed != null) {
            runCatching { DocumentsContract.deleteDocument(resolver, docUri(backupDocId)) }
            return true
        }
        runCatching { DocumentsContract.renameDocument(resolver, docUri(backupDocId), name) }
        return false
    }

    private fun copyStagedFallback(parent: String, name: String, stagingDocId: String, path: String) {
        try {
            val destUri = findChild(parent, name)?.let { docUri(it.docId) }
                ?: DocumentsContract.createDocument(resolver, docUri(parent), MIME_OCTET, name)
                ?: throw IOException("cannot commit file: $path")
            copyStream(docUri(stagingDocId), destUri, path)
        } finally {
            runCatching { DocumentsContract.deleteDocument(resolver, docUri(stagingDocId)) }
        }
    }

    private fun copyStream(srcUri: Uri, destUri: Uri, path: String) {
        val input = resolver.openInputStream(srcUri)
            ?: throw IOException("cannot read staged file: $path")
        input.use { inp ->
            val out = openOutput(destUri) ?: throw IOException("cannot open for write: $path")
            out.use { inp.copyTo(it) }
        }
    }

    override suspend fun <T> read(path: String, reader: suspend (InputStream) -> T): T =
        withContext(Dispatchers.IO) {
            val docId = resolveFile(path) ?: throw FileNotFoundException(path)
            val input = resolver.openInputStream(docUri(docId))
                ?: throw IOException("cannot open for read: $path")
            input.use { reader(it) }
        }

    override suspend fun list(dir: String): List<String> = withContext(Dispatchers.IO) {
        val parent = resolveDir(segments(dir), create = false) ?: return@withContext emptyList()
        buildList {
            resolver.query(
                childrenUri(parent),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val childName = c.getString(0) ?: continue
                    // Staging files are an internal write detail, never blobs.
                    if (!isStagingName(childName)) add(childName)
                }
            }
        }
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        val segments = segments(path)
        if (segments.isEmpty()) return@withContext
        ioMutex.withLock {
            val parent = resolveDir(segments.dropLast(1), create = false) ?: return@withLock
            val child = findChild(parent, segments.last()) ?: return@withLock
            try {
                DocumentsContract.deleteDocument(resolver, docUri(child.docId))
            } catch (_: FileNotFoundException) {
                // Already removed by a concurrent delete.
            }
        }
    }

    override suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        val segments = segments(path)
        if (segments.isEmpty()) return@withContext true
        val parent = resolveDir(segments.dropLast(1), create = false) ?: return@withContext false
        findChild(parent, segments.last()) != null
    }

    // --- DocumentsContract helpers ---

    private data class Child(val docId: String, val isDir: Boolean)

    private fun docUri(docId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)

    private fun childrenUri(parentDocId: String): Uri =
        DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)

    private fun openOutput(uri: Uri): OutputStream? {
        val truncated = try {
            resolver.openOutputStream(uri, "wt")
        } catch (_: UnsupportedOperationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IOException) {
            null
        }
        return truncated ?: resolver.openOutputStream(uri, "w")
    }

    private fun findChild(parentDocId: String, name: String): Child? {
        resolver.query(
            childrenUri(parentDocId),
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name) {
                    val id = c.getString(0) ?: continue
                    return Child(id, c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
                }
            }
        }
        return null
    }

    /** Walks (optionally creating) directory [segments]; returns the deepest doc id. */
    private fun resolveDir(segments: List<String>, create: Boolean): String? {
        var parent = rootDocId
        for (seg in segments) {
            val existing = findChild(parent, seg)
            parent = when {
                existing != null && existing.isDir -> existing.docId
                existing != null -> return null // a file blocks this path
                create -> {
                    val uri = DocumentsContract.createDocument(
                        resolver, docUri(parent), DocumentsContract.Document.MIME_TYPE_DIR, seg,
                    ) ?: return null
                    DocumentsContract.getDocumentId(uri)
                }
                else -> return null
            }
        }
        return parent
    }

    /** Resolves a file path to its doc id, or null if any segment is missing or is a directory. */
    private fun resolveFile(path: String): String? {
        val segments = segments(path)
        if (segments.isEmpty()) return null
        val parent = resolveDir(segments.dropLast(1), create = false) ?: return null
        return findChild(parent, segments.last())?.takeIf { !it.isDir }?.docId
    }

    private fun segments(path: String): List<String> =
        path.split('/').filter { it.isNotEmpty() }.onEach { seg ->
            if (seg == "." || seg == "..") throw IOException("invalid path segment: $seg")
        }

    private fun stagingName(name: String): String =
        "$STAGING_PREFIX$name-${stagingCounter.incrementAndGet()}"

    private fun isStagingName(name: String): Boolean = name.startsWith(STAGING_PREFIX)

    /** MIME type used when creating backup blobs in the SAF tree. */
    companion object {
        private const val MIME_OCTET = "application/octet-stream"
        private const val STAGING_PREFIX = ".tmp-"
        private val stagingCounter = AtomicLong(0L)
    }
}
