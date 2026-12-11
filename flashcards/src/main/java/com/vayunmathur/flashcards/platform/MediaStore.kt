package com.vayunmathur.flashcards.platform

import android.content.Context
import android.net.Uri
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.IOException

/**
 * App-private storage for card images. Images are referenced from note fields as
 * markdown `![alt](filename)` and stored as files under `filesDir/media/<name>`.
 * Pure file plumbing (no scheduling or DB) so it is easy to reason about.
 *
 * The media directory is created lazily on write so constructing [MediaStore]
 * during composition never performs main-thread disk I/O.
 */
class MediaStore(context: Context) {

    private val dir: File = File(context.applicationContext.filesDir, DIR)

    /** Resolves a bare media [name] to its file (may not exist). */
    fun resolve(name: String): File = File(dir, safeName(name))

    /**
     * Reduces [name] to a bare filename inside [dir]. Names come from
     * untrusted sources (an .apkg's media manifest, `![](…)` references in
     * imported note fields), so a name like `../../databases/flashcards-db`
     * must never escape the media directory and overwrite/read other
     * app-private files on import or export.
     */
    private fun safeName(name: String): String {
        val bare = name.substringAfterLast('/').substringAfterLast('\\').trim()
        return bare.takeIf { it.isNotEmpty() && it != "." && it != ".." } ?: "_"
    }

    /**
     * Copies the picked [uri] into media storage under a unique name and returns
     * the bare filename to embed as `![](name)`. Returns null if the copy fails
     * or exceeds [MAX_IMAGE_BYTES].
     */
    fun import(context: Context, uri: Uri): String? {
        dir.mkdirs()
        val ext = extensionFor(context, uri)
        val name = "img_${System.currentTimeMillis()}_${(0..9999).random()}$ext"
        val target = File(dir, name)
        return try {
            val copied = copyStreamToFile(context, uri, target)
            if (copied) {
                name
            } else {
                target.delete()
                null
            }
        } catch (e: IOException) {
            target.delete()
            Log.error(TAG, "Failed to import media from $uri", e)
            null
        } catch (e: SecurityException) {
            target.delete()
            Log.error(TAG, "Permission denied importing media from $uri", e)
            null
        }
    }

    private fun copyStreamToFile(context: Context, uri: Uri, target: File): Boolean =
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                val buf = ByteArray(COPY_BUFFER_BYTES)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_IMAGE_BYTES) {
                        throw IOException("Image exceeds $MAX_IMAGE_BYTES bytes")
                    }
                    output.write(buf, 0, n)
                }
                true
            }
        } ?: false

    /** Copies raw [bytes] to media storage under [name] (renaming on collision). */
    fun writeBytes(name: String, bytes: ByteArray): String {
        dir.mkdirs()
        val target = uniqueFile(name)
        target.writeBytes(bytes)
        return target.name
    }

    private fun uniqueFile(name: String): File {
        var candidate = resolve(name)
        if (!candidate.exists()) return candidate
        val bare = candidate.name
        val base = bare.substringBeforeLast('.', bare)
        val ext = bare.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base($i)$ext")
            i++
        }
        return candidate
    }

    /** Deletes any media files not present in [usedNames]. */
    fun garbageCollect(usedNames: Set<String>) {
        dir.listFiles()?.forEach { file ->
            if (file.name !in usedNames) file.delete()
        }
    }

    private fun extensionFor(context: Context, uri: Uri): String {
        val type = context.contentResolver.getType(uri)
        return when {
            type == "image/png" -> ".png"
            type == "image/webp" -> ".webp"
            type == "image/gif" -> ".gif"
            type == "image/jpeg" -> ".jpg"
            else -> ".jpg"
        }
    }

    /** Media directory name and the markdown image-reference pattern. */
    companion object {
        private const val TAG = "MediaStore"
        private const val DIR = "media"
        private const val COPY_BUFFER_BYTES = 8 * 1024
        internal const val MAX_IMAGE_BYTES = 25L * 1024 * 1024

        /**
         * Files that must travel with the flashcards database in a backup: the
         * whole media directory as a single entry, so restore recreates it in
         * place. Without this, a restored database references image files that
         * were never backed up and every embedded image renders blank.
         */
        fun backupFiles(context: Context): List<File> =
            listOf(File(context.filesDir, DIR).apply { mkdirs() })

        private val imageRegex = Regex("""!\[[^\]]*]\(([^)]+)\)""")

        /** The set of media filenames referenced by an `![alt](name)` in [md]. */
        fun referenced(md: String): Set<String> =
            imageRegex.findAll(md).map { it.groupValues[1].trim() }.toSet()
    }
}
