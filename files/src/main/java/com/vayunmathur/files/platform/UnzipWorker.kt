package com.vayunmathur.files.platform

import android.content.Context
import android.os.StatFs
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
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.zip.ZipInputStream

private const val TAG_UNZIP = "UnzipWorker"

/** Background archive extraction with a byte budget, zip-slip checks, and all-or-nothing cleanup of partial output. */
class UnzipWorker(
    context: Context,
    params: WorkerParameters,
) : ProgressNotificationWorker(
        context,
        params,
        channelId = "unzip_progress_channel",
        notificationIdBase = 2,
        channelNameRes = R.string.unzip_channel_name,
        contentTitleRes = R.string.unzipping,
    ) {
    override suspend fun doWork(): Result {
        val zipPathString = inputData.getString("zip_path") ?: return Result.failure()
        val destPathString = inputData.getString("dest_path") ?: return Result.failure()
        // The caller checks the archive's declared size against this too, but the declaration comes
        // from the archive and can lie, so the real ceiling is enforced here as bytes are written.
        // Fall back to the destination volume's extraction budget if no budget was passed.
        val destDir = File(destPathString)
        val rawBudget = inputData.getLong("size_budget", -1L)
        val budget =
            if (rawBudget >= 0L) {
                rawBudget
            } else {
                ArchiveLimits.extractionBudget(freeBytesOf(destDir))
            }

        createNotificationChannel()
        tryStartForeground(0)

        // Everything this run created, so a rejected archive does not leave its partial output behind.
        val extracted = mutableListOf<File>()
        val createdDirs = mutableListOf<File>()

        return try {
            withContext(Dispatchers.IO) {
                extractArchive(File(zipPathString), destDir, budget, extracted, createdDirs)
            }
            Result.success()
        } catch (e: CancellationException) {
            cleanUpPartial(extracted, createdDirs)
            throw e
        } catch (e: ArchiveTooLargeException) {
            Log.status(TAG_UNZIP, "archive exceeds its extraction budget", e)
            cleanUpPartial(extracted, createdDirs)
            AppMessages.show(applicationContext.getString(R.string.unzip_too_large))
            Result.failure()
        } catch (e: IOException) {
            Log.status(TAG_UNZIP, "failed to extract archive", e)
            cleanUpPartial(extracted, createdDirs)
            AppMessages.show(applicationContext.getString(R.string.unzip_failed))
            Result.failure()
        } catch (e: IllegalArgumentException) {
            // Malformed UTF-8 entry names in ZipInputStream or invalid path characters.
            Log.status(TAG_UNZIP, "failed to extract archive", e)
            cleanUpPartial(extracted, createdDirs)
            AppMessages.show(applicationContext.getString(R.string.unzip_failed))
            Result.failure()
        } catch (e: SecurityException) {
            Log.status(TAG_UNZIP, "failed to extract archive", e)
            cleanUpPartial(extracted, createdDirs)
            AppMessages.show(applicationContext.getString(R.string.unzip_failed))
            Result.failure()
        } finally {
            cancelNotification()
        }
    }

    private suspend fun extractArchive(
        zipFile: File,
        destDir: File,
        budget: Long,
        extracted: MutableList<File>,
        createdDirs: MutableList<File>,
    ) {
        val destDirCanonical = destDir.canonicalFile
        val zipFileSize = zipFile.length()
        val progress = ProgressTracker(zipFileSize)
        FileInputStream(zipFile).use { fis ->
            ZipInputStream(ProgressInputStream(fis, progress)).use { zipInputStream ->
                var totalWritten = 0L
                var entryCount = 0
                var entry = zipInputStream.nextEntry
                while (entry != null) {
                    currentCoroutineContext().ensureActive()
                    if (++entryCount > ArchiveLimits.MAX_ENTRIES) {
                        throw ArchiveTooLargeException()
                    }
                    totalWritten =
                        extractOneEntry(
                            zipInputStream,
                            destDirCanonical,
                            entry.name,
                            entry.isDirectory,
                            extracted,
                            createdDirs,
                            budget,
                            totalWritten,
                        )
                    zipInputStream.closeEntry()
                    entry = zipInputStream.nextEntry
                }
            }
        }
    }

    private suspend fun extractOneEntry(
        zipInputStream: ZipInputStream,
        destDirCanonical: File,
        entryName: String,
        isDirectory: Boolean,
        extracted: MutableList<File>,
        createdDirs: MutableList<File>,
        budget: Long,
        totalWritten: Long,
    ): Long {
        val entryFile = ArchiveLimits.resolveEntry(destDirCanonical, entryName)
        if (entryFile == null) {
            Log.status(TAG_UNZIP, "Skipped unsafe archive entry outside destination")
            return totalWritten
        }
        if (isDirectory) {
            if (entryFile.isFile) throw IOException("Archive entry is an existing file: $entryName")
            ensureDirectory(entryFile, createdDirs)
            return totalWritten
        }
        // A non-directory entry resolving to the destination root itself (e.g. "" or ".")
        // cannot be written as a file without clobbering or replacing the target folder.
        if (entryFile == destDirCanonical) return totalWritten
        // Never overwrite what was already in the destination. Truncating an
        // existing file here would destroy it even when a later entry then
        // fails (budget, corrupt data), because cleanup can only delete the
        // partial output, not restore the original contents. Refusing keeps
        // extraction all-or-nothing: this run's new files are cleaned up and
        // every pre-existing file stays exactly as it was. This also covers
        // an archive listing the same name twice.
        if (Files.exists(entryFile.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("File already exists: $entryName")
        }
        entryFile.parentFile?.let { ensureDirectory(it, createdDirs) }
        val out =
            Files.newOutputStream(
                entryFile.toPath(),
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
            )
        extracted.add(entryFile)
        out.use { stream ->
            return totalWritten + copyBounded(zipInputStream, stream, budget - totalWritten)
        }
    }

    /**
     * Creates [dir] (and any missing ancestors), recording exactly the directories this run
     * created in [createdDirs]. Pre-existing directories are never recorded, so cleanup can
     * remove this run's folders without ever touching ones that were already there.
     */
    private fun ensureDirectory(
        dir: File,
        createdDirs: MutableList<File>,
    ) {
        if (dir.isDirectory) return
        val missing = mutableListOf<File>()
        var current: File? = dir
        while (current != null && !current.isDirectory) {
            missing.add(current)
            current = current.parentFile
        }
        dir.mkdirs()
        missing.filter { it.isDirectory && it !in createdDirs }.forEach { createdDirs.add(it) }
        if (!dir.isDirectory) {
            throw IOException("Could not create directory: ${dir.path}")
        }
    }

    private fun cleanUpPartial(
        extracted: List<File>,
        createdDirs: List<File>,
    ) {
        extracted.forEach { runCatching { it.delete() } }
        // Deepest first; delete() only succeeds on an empty directory, so anything that
        // somehow still holds content is left alone rather than emptied by force.
        createdDirs
            .sortedByDescending { it.path.count { c -> c == File.separatorChar } }
            .forEach { runCatching { it.delete() } }
    }

    /**
     * Copies one entry, refusing to write more than [remaining] bytes.
     *
     * A plain copy would follow the entry to its end, which is exactly what a zip bomb relies on: a
     * few kilobytes of input can ask for gigabytes of output.
     */
    private suspend fun copyBounded(
        input: InputStream,
        out: OutputStream,
        remaining: Long,
    ): Long {
        if (remaining < 0) throw ArchiveTooLargeException()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var written = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read == -1) break
            if (read > remaining - written) throw ArchiveTooLargeException()
            out.write(buffer, 0, read)
            written += read
        }
        return written
    }

    private fun freeBytesOf(destPath: File): Long =
        runCatching {
            var probe: File? = destPath
            while (probe != null && !probe.exists()) {
                probe = probe.parentFile
            }
            val target = probe ?: return@runCatching 0L
            StatFs(target.absolutePath).availableBytes
        }.getOrDefault(0L)

    /** Counts compressed bytes read so the notification shows real progress. */
    private inner class ProgressTracker(
        private val total: Long,
    ) {
        private var bytesRead = 0L

        fun addBytes(count: Long) {
            bytesRead += count
            updateProgress(bytesRead, total)
        }
    }

    /** Forwards reads while reporting compressed progress to [tracker]. */
    private inner class ProgressInputStream(
        input: FileInputStream,
        private val tracker: ProgressTracker,
    ) : FilterInputStream(input) {
        override fun read(): Int {
            val byte = super.read()
            if (byte != -1) tracker.addBytes(1)
            return byte
        }

        override fun read(
            buffer: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            val count = super.read(buffer, off, len)
            if (count != -1) tracker.addBytes(count.toLong())
            return count
        }
    }
}
