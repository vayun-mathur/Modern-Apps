package com.vayunmathur.backup.data.files

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.vayunmathur.backup.data.backend.BackupRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

/**
 * Standalone encrypted file/media backup: enumerates the user's photos, videos, and
 * audio via [MediaStore], encrypts each through the [BackupRepository] into the
 * backend under `files/`, and records a manifest at `files/index.json`. Unlike the
 * privileged app-data transport, this path is exercisable on a normal device.
 *
 * Restore writes decrypted copies into the app's external files dir under
 * `BackupRestore/` (writing back into the shared MediaStore collections would need
 * additional user consent per item).
 */
class FileBackupManager(
    private val context: Context,
    private val repo: BackupRepository,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Backs up all enumerated media; returns the number of files stored in this run. */
    suspend fun backupAll(onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int =
        withContext(Dispatchers.IO) {
            val items = enumerate()
            onProgress(0, items.size)
            // Start from the previous manifest: an item that fails this run (or a
            // run that enumerates nothing because media permission was revoked)
            // must not erase its existing entry, or the still-present blob becomes
            // unrestorable. Entries are only replaced by a successful re-backup.
            val merged = LinkedHashMap<String, FileEntry>()
            for (entry in listBackedUp()) merged[entry.fileId] = entry
            var stored = 0
            for ((i, item) in items.withIndex()) {
                val result = runCatching {
                    val input = context.contentResolver.openInputStream(item.uri)
                        ?: throw IOException("cannot open ${item.entry.displayName}")
                    input.use { repo.writeEncrypted(BackupRepository.filePath(item.entry.fileId), it) }
                }
                result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                if (result.isSuccess) {
                    merged[item.entry.fileId] = item.entry
                    stored++
                }
                onProgress(i + 1, items.size)
            }
            repo.writeEncrypted(INDEX, json.encodeToString(FileIndex(merged.values.toList())).toByteArray())
            stored
        }

    /**
     * The manifest of previously backed-up files (empty if none).
     *
     * Decryption failures (wrong recovery code / tampered ciphertext) and I/O
     * failures propagate so callers never mistake an unreadable manifest for an
     * empty backup set (which would wipe existing entries on the next backup or
     * report 0 restored files silently). Only malformed JSON after a valid
     * decrypt yields an empty list.
     */
    suspend fun listBackedUp(): List<FileEntry> {
        if (!repo.exists(INDEX)) return emptyList()
        val raw = repo.readEncrypted(INDEX).decodeToString()
        return try {
            json.decodeFromString<FileIndex>(raw).files
        } catch (_: SerializationException) {
            emptyList()
        }
    }

    /** Restores backed-up files into the app external `BackupRestore/` dir; returns count restored. */
    suspend fun restoreAll(onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int =
        withContext(Dispatchers.IO) {
            val entries = listBackedUp()
            val externalRoot = context.getExternalFilesDir(null)
                ?: throw IOException("External storage is unavailable")
            val baseDir = File(externalRoot, "BackupRestore")
            onProgress(0, entries.size)
            var restored = 0
            // Targets already claimed in this run, keyed case-insensitively
            // because Android external storage (FUSE/casefold) treats Photo.jpg
            // and photo.jpg as the same file. Two distinct backed-up files
            // sharing a directory and name would otherwise silently drop the
            // first while counting it as restored.
            val claimed = HashMap<String, String>()
            for ((i, e) in entries.withIndex()) {
                val outFile = claimedTarget(restoreTarget(baseDir, e), e, claimed)
                if (restoreEntry(outFile, e)) {
                    claimed[claimKey(outFile)] = e.fileId
                    restored++
                }
                onProgress(i + 1, entries.size)
            }
            restored
        }

    /** Decrypts [entry] into a sibling temp file and moves it onto [outFile] only on success. */
    private suspend fun restoreEntry(outFile: File, entry: FileEntry): Boolean {
        var tempFile: File? = null
        val result = runCatching {
            val parent = requireNotNull(outFile.parentFile) { "invalid restore target" }
            parent.mkdirs()
            val staged = File.createTempFile(".restore-", ".tmp", parent)
            tempFile = staged
            FileOutputStream(staged).use { repo.readEncryptedTo(BackupRepository.filePath(entry.fileId), it) }
            commitRestoredFile(staged, outFile)
            tempFile = null
        }
        tempFile?.delete()
        result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        return result.isSuccess
    }

    private fun commitRestoredFile(staged: File, outFile: File) {
        if (outFile.isDirectory) throw IOException("restore target is a directory: ${outFile.name}")
        if (staged.renameTo(outFile)) return
        if (!outFile.exists()) throw IOException("cannot commit restored file: ${outFile.name}")
        replaceExistingFile(staged, outFile)
    }

    private fun replaceExistingFile(staged: File, outFile: File) {
        val parent = requireNotNull(outFile.parentFile) { "invalid restore target" }
        val backup = File.createTempFile(".restore-prev-", ".tmp", parent)
        backup.delete()
        if (!outFile.renameTo(backup)) {
            throw IOException("cannot replace restored file: ${outFile.name}")
        }
        if (staged.renameTo(outFile)) {
            backup.delete()
            return
        }
        backup.renameTo(outFile)
        throw IOException("cannot commit restored file: ${outFile.name}")
    }

    /**
     * The file [entry] restores to under [baseDir]. The stored relative path is
     * joined segment by segment rather than concatenated: MediaStore yields `/`
     * for volume-root files (an absolute-looking child would escape [baseDir]
     * and never restore), and a path without a trailing separator would glue
     * onto the display name (`Picturesphoto.jpg`). Segments that are blank,
     * `.` or `..` are dropped so a stored entry can never resolve outside the
     * restore directory.
     */
    private fun restoreTarget(baseDir: File, entry: FileEntry): File {
        var dir = baseDir
        for (rawSegment in entry.relativePath.split('/', '\\')) {
            val segment = rawSegment.trim()
            if (isSafeSegment(segment)) {
                dir = File(dir, segment)
            }
        }
        val fallbackName = sanitizeLeaf(entry.fileId) ?: "file"
        val name = sanitizeLeaf(entry.displayName) ?: fallbackName
        val candidate = File(dir, name)
        val canonicalBase = baseDir.canonicalFile.toPath()
        val canonicalTarget = candidate.canonicalFile.toPath()
        if (!canonicalTarget.startsWith(canonicalBase)) {
            throw IOException("restore target escapes restore directory")
        }
        return candidate
    }

    private fun isSafeSegment(segment: String): Boolean =
        segment.isNotEmpty() && segment !in UNSAFE_SEGMENTS && '\u0000' !in segment

    private fun sanitizeLeaf(raw: String): String? =
        raw.substringAfterLast('/').substringAfterLast('\\')
            .trim()
            .takeIf { isSafeSegment(it) }

    private fun claimKey(file: File): String = file.absolutePath.lowercase(Locale.ROOT)

    /**
     * [target], unless a different backed-up file already restored to it in
     * this run — then a sibling name carrying this entry's file id, so both
     * files survive. Re-restoring the same file id to the same target (a
     * repeated manifest entry) keeps the plain name.
     */
    private fun claimedTarget(target: File, entry: FileEntry, claimed: Map<String, String>): File {
        if (claimed[claimKey(target)].let { it == null || it == entry.fileId }) return target
        val suffix = entry.fileId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            .ifEmpty { "duplicate" }
        var candidate = File(target.parentFile, disambiguatedName(target.name, suffix))
        var attempt = 2
        while (claimed[claimKey(candidate)].let { it != null && it != entry.fileId }) {
            candidate = File(target.parentFile, disambiguatedName(target.name, "$suffix-$attempt"))
            attempt++
        }
        return candidate
    }

    /** [name] with [suffix] inserted before its extension (`photo.jpg` → `photo-id2.jpg`). */
    private fun disambiguatedName(name: String, suffix: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) {
            name.substring(0, dot) + "-" + suffix + name.substring(dot)
        } else {
            "$name-$suffix"
        }
    }

    private data class Item(val uri: Uri, val entry: FileEntry)

    private suspend fun enumerate(): List<Item> = withContext(Dispatchers.IO) {
        buildList {
            for (collection in COLLECTIONS) {
                queryCollection(collection, this)
            }
        }
    }

    private fun queryCollection(collection: Collection, out: MutableList<Item>) {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
        val cursor = try {
            context.contentResolver.query(collection.uri, projection, null, null, null)
        } catch (ignored: SecurityException) {
            // Partial media grants (e.g. photos granted, audio denied) must not
            // abort backup of the granted collections.
            return
        }
        cursor?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val pathCol = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            val mimeCol = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
            val sizeCol = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val dateCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val name = c.getString(nameCol) ?: continue
                val relPath = if (pathCol >= 0) c.getString(pathCol) ?: "" else ""
                val uri = ContentUris.withAppendedId(collection.uri, id)
                out.add(
                    Item(
                        uri = uri,
                        entry = FileEntry(
                            fileId = fileId(collection.type, relPath, name),
                            displayName = name,
                            relativePath = relPath,
                            mimeType = if (mimeCol >= 0) {
                                c.getString(mimeCol) ?: "application/octet-stream"
                            } else {
                                "application/octet-stream"
                            },
                            size = if (sizeCol >= 0) c.getLong(sizeCol) else 0L,
                            dateModified = if (dateCol >= 0) c.getLong(dateCol) else 0L,
                            mediaType = collection.type,
                        ),
                    ),
                )
            }
        }
    }

    private fun fileId(type: String, relativePath: String, name: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$type/$relativePath$name".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private data class Collection(val uri: Uri, val type: String)

    /** Manifest path and media collections backed up by [FileBackupManager]. */
    companion object {
        private const val INDEX = "${BackupRepository.FILES_DIR}/index.json"
        private val UNSAFE_SEGMENTS = setOf(".", "..")

        private val COLLECTIONS = listOf(
            Collection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image"),
            Collection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video"),
            Collection(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "audio"),
        )
    }
}
