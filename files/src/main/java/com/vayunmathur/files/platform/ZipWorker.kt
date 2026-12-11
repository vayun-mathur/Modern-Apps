package com.vayunmathur.files.platform

import android.content.Context
import androidx.work.WorkerParameters
import com.vayunmathur.files.R
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val TAG_ZIP = "ZipWorker"

/**
 * Background archive creation that refuses to overwrite or archive its own
 * destination and removes partial output on failure.
 */

class ZipWorker(
    context: Context,
    params: WorkerParameters,
) : ProgressNotificationWorker(
        context,
        params,
        channelId = "zip_progress_channel",
        notificationIdBase = 1,
        channelNameRes = R.string.zip_channel_name,
        contentTitleRes = R.string.archiving,
    ) {
    override suspend fun doWork(): Result {
        val sourcePaths =
            inputData
                .getNullableStringArray("source_paths")
                ?.filterNotNull()
                ?.toTypedArray()
                ?: return Result.failure()
        val destPathString = inputData.getString("dest_path") ?: return Result.failure()
        val destFile = File(destPathString)

        createNotificationChannel()
        tryStartForeground(0)

        // Refusals happen before the try below on purpose: that block deletes
        // the destination on failure, which is only safe for a file this run
        // created - never for one it refused to touch.
        try {
            checkDestination(sourcePaths, destFile)
        } catch (e: IOException) {
            Log.status(TAG_ZIP, "refused archive destination", e)
            AppMessages.show(applicationContext.getString(R.string.archive_failed))
            cancelNotification()
            return Result.failure()
        } catch (e: SecurityException) {
            Log.status(TAG_ZIP, "refused archive destination", e)
            AppMessages.show(applicationContext.getString(R.string.archive_failed))
            cancelNotification()
            return Result.failure()
        } catch (e: IllegalArgumentException) {
            Log.status(TAG_ZIP, "refused archive destination", e)
            AppMessages.show(applicationContext.getString(R.string.archive_failed))
            cancelNotification()
            return Result.failure()
        }

        var createdDest = false
        return try {
            withContext(Dispatchers.IO) {
                archiveSources(sourcePaths, destFile) { createdDest = true }
            }
            Result.success()
        } catch (e: CancellationException) {
            if (createdDest) runCatching { destFile.delete() }
            throw e
        } catch (e: IOException) {
            Log.status(TAG_ZIP, "failed to create archive", e)
            // Only remove destFile if CREATE_NEW succeeded for this run: never
            // delete a pre-existing file that raced us.
            if (createdDest) runCatching { destFile.delete() }
            AppMessages.show(applicationContext.getString(R.string.archive_failed))
            Result.failure()
        } catch (e: SecurityException) {
            Log.status(TAG_ZIP, "failed to create archive", e)
            if (createdDest) runCatching { destFile.delete() }
            AppMessages.show(applicationContext.getString(R.string.archive_failed))
            Result.failure()
        } catch (e: IllegalArgumentException) {
            Log.status(TAG_ZIP, "failed to create archive", e)
            if (createdDest) runCatching { destFile.delete() }
            AppMessages.show(applicationContext.getString(R.string.archive_failed))
            Result.failure()
        } finally {
            cancelNotification()
        }
    }

    /**
     * Opening the destination truncates it, so never start if it already
     * exists, is one of the sources, or sits inside a source directory
     * (it would be read back into its own archive as it grows).
     */
    private fun checkDestination(
        sourcePaths: Array<String>,
        destFile: File,
    ) {
        if (Files.exists(destFile.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Archive already exists: ${destFile.path}")
        }
        val destCanonical = destFile.canonicalFile
        for (sourcePath in sourcePaths) {
            val source = File(sourcePath).canonicalFile
            val insideSource =
                destCanonical == source ||
                    (source.isDirectory && isPathWithin(source.path, destCanonical.path))
            if (insideSource) throw IOException("Archive would contain itself: ${destFile.path}")
        }
    }

    private suspend fun archiveSources(
        sourcePaths: Array<String>,
        destFile: File,
        onDestCreated: () -> Unit,
    ) {
        var totalSize = 0L
        sourcePaths.forEach { totalSize += calculateTotalSize(File(it)) }

        var bytesZipped = 0L
        val outStream =
            Files.newOutputStream(
                destFile.toPath(),
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
            )
        onDestCreated()
        outStream.use { fos ->
            ZipOutputStream(fos).use { zipOut ->
                for (pathString in sourcePaths) {
                    currentCoroutineContext().ensureActive()
                    addToZip(File(pathString), "", zipOut) { bytes ->
                        bytesZipped += bytes
                        updateProgress(bytesZipped, totalSize)
                    }
                }
            }
        }
    }

    private fun calculateTotalSize(file: File): Long {
        // Never follow symlinks: a link back to an ancestor causes infinite recursion
        // (StackOverflowError) and an external link would archive files outside the tree.
        if (Files.isSymbolicLink(file.toPath()) || !file.exists()) return 0L
        return if (file.isDirectory) {
            file.listFiles()?.sumOf { calculateTotalSize(it) } ?: 0L
        } else {
            file.length()
        }
    }

    private suspend fun addToZip(
        file: File,
        base: String,
        zipOutputStream: ZipOutputStream,
        onProgress: (Long) -> Unit,
    ) {
        currentCoroutineContext().ensureActive()
        if (Files.isSymbolicLink(file.toPath()) || !file.exists()) return
        val entryName = if (base.isEmpty()) file.name else "$base/${file.name}"

        if (file.isDirectory) {
            addDirectoryToZip(file, entryName, zipOutputStream, onProgress)
        } else {
            addFileToZip(file, entryName, zipOutputStream, onProgress)
        }
    }

    private suspend fun addDirectoryToZip(
        dir: File,
        entryName: String,
        zipOutputStream: ZipOutputStream,
        onProgress: (Long) -> Unit,
    ) {
        val rawChildren = dir.listFiles() ?: throw IOException("Could not list directory: ${dir.path}")
        val children = rawChildren.filterNot { Files.isSymbolicLink(it.toPath()) }
        if (children.isEmpty()) {
            zipOutputStream.putNextEntry(ZipEntry("$entryName/"))
            zipOutputStream.closeEntry()
        } else {
            for (child in children) {
                addToZip(child, entryName, zipOutputStream, onProgress)
            }
        }
    }

    private suspend fun addFileToZip(
        file: File,
        entryName: String,
        zipOutputStream: ZipOutputStream,
        onProgress: (Long) -> Unit,
    ) {
        zipOutputStream.putNextEntry(ZipEntry(entryName))
        val countingOut = CountingOutputStream(zipOutputStream, onProgress)
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        FileInputStream(file).use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read == -1) break
                countingOut.write(buffer, 0, read)
            }
        }
        countingOut.flush()
        zipOutputStream.closeEntry()
    }

    private class CountingOutputStream(
        out: OutputStream,
        private val onProgress: (Long) -> Unit,
    ) : FilterOutputStream(out) {
        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) {
            super.write(b, off, len)
            onProgress(len.toLong())
        }

        override fun write(b: Int) {
            super.write(b)
            onProgress(1)
        }
    }
}
