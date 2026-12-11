@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.notes.platform

import kotlin.uuid.Uuid
import android.content.Context
import android.net.Uri
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Stores note images as files under `filesDir/note_images`. A [com.vayunmathur.notes.data.NoteBlock.Image]
 * references an image by file name only, so the note database stays small and the
 * images survive app restarts.
 *
 * File names are content-addressed (`sha256.jpg` over the file bytes): identical
 * images dedupe to one file, which is what the relay blob store keys on.
 */
object NoteImageStore {
    private const val TAG = "NoteImageStore"
    private const val INVALID_FILE_SENTINEL = ".invalid"

    private fun dir(context: Context): File =
        File(context.filesDir, "note_images").apply { mkdirs() }

    /**
     * True when [fileName] is a single plain file name with no path separators,
     * traversal segments, or NUL bytes. Guards [fileFor] and [delete] against
     * crafted or corrupted image block references escaping `filesDir/note_images`.
     */
    internal fun isSafeFileName(fileName: String): Boolean {
        if (fileName.isBlank() || fileName == "." || fileName == "..") return false
        return '/' !in fileName && '\\' !in fileName && '\u0000' !in fileName
    }

    fun fileFor(context: Context, fileName: String): File {
        val base = dir(context)
        if (!isSafeFileName(fileName)) return File(base, INVALID_FILE_SENTINEL)
        val candidate = File(base, fileName)
        return try {
            if (candidate.canonicalFile.parentFile == base.canonicalFile) {
                candidate
            } else {
                File(base, INVALID_FILE_SENTINEL)
            }
        } catch (e: IOException) {
            Log.status(TAG, "canonical path check failed for $fileName", e)
            File(base, INVALID_FILE_SENTINEL)
        }
    }

    /**
     * Files that must travel with the notes database in a backup: the whole
     * images directory as a single entry, so restore recreates it in place.
     * Without this, a restored database references image files that were
     * never backed up and every embedded image renders blank.
     */
    fun backupFiles(context: Context): List<File> = listOf(dir(context))

    /** Copies [uri] into the images dir and returns the new file name, or null on failure. */
    // Broad catch is deliberate: any content-provider failure mode means "no file"
    // per this function's contract, and the failure is logged below.
    @Suppress("TooGenericExceptionCaught")
    fun import(context: Context, uri: Uri): String? {
        // Use a `tmp_` prefix (never `img_`) so concurrent startup migration
        // cannot treat an in-flight import temp file as a legacy `img_*` image.
        val tmp = File(dir(context), "tmp_${Uuid.random()}.tmp")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            } ?: run {
                tmp.delete()
                return null
            }
            val name = contentName(tmp)
            val dest = File(dir(context), name)
            // Content-addressed: an identical image may already exist.
            if (dest.exists()) {
                tmp.delete()
            } else if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            name
        } catch (e: Exception) {
            Log.status(TAG, "import failed for $uri", e)
            tmp.delete()
            null
        }
    }

    fun delete(context: Context, fileName: String) {
        if (!isSafeFileName(fileName)) return
        try {
            val target = fileFor(context, fileName)
            if (target.name != INVALID_FILE_SENTINEL) target.delete()
        } catch (e: SecurityException) {
            Log.status(TAG, "delete failed for $fileName", e)
        }
    }

    /**
     * One-time migration from legacy `img_<uuid>.jpg` names to content-addressed
     * `sha256.jpg` names. Copies (never moves) each legacy file to its hashed name
     * so a crash mid-migration can't lose data, and returns the old->new rename map
     * for [com.vayunmathur.notes.data.NotesRepository.migrateImageReferences].
     * Already-hashed files are left alone and omitted from the map.
     */
    fun migrateToContentAddressed(context: Context): Map<String, String> {
        val directory = dir(context)
        val files = try {
            directory.listFiles()?.toList().orEmpty()
        } catch (e: SecurityException) {
            Log.status(TAG, "listing note_images failed", e)
            return emptyMap()
        }
        val renames = mutableMapOf<String, String>()
        for (file in files) {
            val hashed = hashedNameForMigration(directory, file) ?: continue
            renames[file.name] = hashed
        }
        return renames
    }

    /**
     * Copies [file] to its content-addressed name in [directory] and returns that
     * name, or null when the file is not a legacy image, is already hashed, or
     * any step failed (failure already logged).
     */
    private fun hashedNameForMigration(directory: File, file: File): String? {
        if (!file.isFile || !file.name.startsWith("img_") || file.name.endsWith(".tmp")) return null
        // IOException only: readBytes/copyTo throw IOException subtypes, and SHA-256
        // is guaranteed on Android so NoSuchAlgorithmException cannot fire here.
        val hashed = try {
            contentName(file)
        } catch (e: IOException) {
            Log.status(TAG, "hash failed for ${file.name}", e)
            return null
        }
        if (hashed == file.name) return null
        try {
            val dest = File(directory, hashed)
            if (!dest.exists()) file.copyTo(dest)
        } catch (e: IOException) {
            Log.status(TAG, "copy failed for ${file.name}", e)
            return null
        }
        return hashed
    }

    /**
     * Deletes legacy `img_<uuid>.jpg` files that were superseded by
     * [migrateToContentAddressed]. Call only after the rename map has been applied
     * to every note (no block references the old names anymore).
     */
    fun pruneMigratedSources(context: Context, renames: Map<String, String>) {
        if (renames.isEmpty()) return
        for (old in renames.keys) {
            if (!old.startsWith("img_")) continue
            try {
                File(dir(context), old).delete()
            } catch (e: SecurityException) {
                Log.status(TAG, "prune failed for $old", e)
            }
        }
    }

    // Streamed, not readBytes(): imported photos can be tens of MB, and loading
    // the whole file to name it risks OOM on the import path.
    private fun contentName(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return "${digest.digest().joinToString("") { "%02x".format(it) }}.jpg"
    }
}
