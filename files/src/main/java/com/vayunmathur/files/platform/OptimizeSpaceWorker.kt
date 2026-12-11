package com.vayunmathur.files.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import android.text.format.Formatter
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
import java.io.FileOutputStream
import java.io.IOException

private const val TAG_OPTIMIZE_WORKER = "OptimizeWorker"
private const val AVIF_QUALITY = 82
private const val AVIF_MIN_SDK = 34

/**
 * Background "Optimize space" conversion that replaces each original only
 * after its smaller AVIF/AV1 replacement is fully written, dated and indexed.
 * A file whose replacement is not smaller, cannot be encoded on this device,
 * or is already in the target format is left untouched and counted skipped.
 */
class OptimizeSpaceWorker(
    context: Context,
    params: WorkerParameters,
) : ProgressNotificationWorker(
        context,
        params,
        channelId = "optimize_progress_channel",
        notificationIdBase = 3,
        channelNameRes = R.string.optimize_channel_name,
        contentTitleRes = R.string.optimizing_space,
    ) {
    override suspend fun doWork(): Result {
        val sourcePaths =
            inputData.getStringArray("source_paths")?.filterNotNull().orEmpty()
        val kindName = inputData.getString("kind") ?: return Result.failure()
        val kind = runCatching { OptimizeKind.valueOf(kindName) }.getOrNull() ?: return Result.failure()
        if (sourcePaths.isEmpty()) return Result.failure()
        createNotificationChannel()
        tryStartForeground(0)
        return try {
            val outcome =
                withContext(Dispatchers.IO) {
                    optimizeAll(sourcePaths.map { File(it) }, kind)
                }
            reportOutcome(outcome)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.status(TAG_OPTIMIZE_WORKER, "optimize failed", e)
            AppMessages.show(applicationContext.getString(R.string.optimize_failed))
            Result.failure()
        } catch (e: SecurityException) {
            Log.status(TAG_OPTIMIZE_WORKER, "optimize denied", e)
            AppMessages.show(applicationContext.getString(R.string.optimize_failed))
            Result.failure()
        } catch (e: IllegalArgumentException) {
            Log.status(TAG_OPTIMIZE_WORKER, "optimize rejected", e)
            AppMessages.show(applicationContext.getString(R.string.optimize_failed))
            Result.failure()
        } finally {
            cancelNotification()
        }
    }

    private data class Outcome(
        var optimized: Int = 0,
        var skipped: Int = 0,
        var failed: Int = 0,
        var savedBytes: Long = 0L,
    )

    private suspend fun optimizeAll(
        sources: List<File>,
        kind: OptimizeKind,
    ): Outcome {
        val outcome = Outcome()
        val sizes = sources.map { runCatching { it.length() }.getOrDefault(0L) }
        val totalBytes = sizes.sum()
        var doneBytes = 0L
        for ((index, source) in sources.withIndex()) {
            currentCoroutineContext().ensureActive()
            try {
                val (result, saved) = optimizeOne(source, kind)
                when (result) {
                    OptimizeResult.OPTIMIZED -> {
                        outcome.optimized++
                        outcome.savedBytes += saved
                    }
                    OptimizeResult.SKIPPED -> outcome.skipped++
                    OptimizeResult.FAILED -> outcome.failed++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.status(TAG_OPTIMIZE_WORKER, "optimize failed for ${source.name}", e)
                outcome.failed++
            } catch (e: SecurityException) {
                Log.status(TAG_OPTIMIZE_WORKER, "optimize denied for ${source.name}", e)
                outcome.failed++
            } catch (e: IllegalArgumentException) {
                Log.status(TAG_OPTIMIZE_WORKER, "optimize rejected for ${source.name}", e)
                outcome.failed++
            } catch (e: IllegalStateException) {
                Log.status(TAG_OPTIMIZE_WORKER, "optimize state error for ${source.name}", e)
                outcome.failed++
            }
            doneBytes += sizes[index]
            updateProgress(doneBytes.coerceAtMost(totalBytes), totalBytes)
        }
        return outcome
    }

    private enum class OptimizeResult { OPTIMIZED, SKIPPED, FAILED }

    private suspend fun optimizeOne(
        source: File,
        kind: OptimizeKind,
    ): Pair<OptimizeResult, Long> {
        val parent = source.parentFile
        return when {
            !source.isFile -> OptimizeResult.SKIPPED to 0L
            parent == null -> OptimizeResult.FAILED to 0L
            else -> optimizeInPlace(source, parent, kind)
        }
    }

    private suspend fun optimizeInPlace(
        source: File,
        parent: File,
        kind: OptimizeKind,
    ): Pair<OptimizeResult, Long> {
        val dates = capturePreservedDates(applicationContext, source)
        val originalSize = source.length()
        val targetExtension =
            when (kind) {
                OptimizeKind.IMAGES -> "avif"
                OptimizeKind.VIDEOS -> "mp4"
                OptimizeKind.AUDIO -> "opus"
            }
        val baseName = source.nameWithoutExtension
        // Encode beside the original so the final rename stays on one volume.
        val temp = File(parent, ".$baseName.optimize-${System.nanoTime()}.$targetExtension.tmp")
        val encodeFile = encodeToTemp(source, temp, kind)
        if (encodeFile == null || encodeFile.length() >= originalSize) {
            runCatching { temp.delete() }
            if (encodeFile != null && encodeFile != temp) runCatching { encodeFile.delete() }
            return OptimizeResult.SKIPPED to 0L
        }
        // Metadata is copied for every kind: photos, videos and audio keep
        // their EXIF-style tags, dates and MediaStore dates, not just photos.
        copyMediaExif(source, encodeFile)
        applyFileTimes(encodeFile, dates)
        // Only now, with a complete smaller replacement on disk, delete the original.
        // A video whose Opus fallback landed in WebM keeps that extension.
        val finalExtension =
            if (kind == OptimizeKind.VIDEOS && encodeFile.extension == "webm") "webm" else targetExtension
        val dest = uniqueDestination(parent, "$baseName.$finalExtension")
        if (!source.delete()) {
            runCatching { temp.delete() }
            return OptimizeResult.FAILED to 0L
        }
        deleteMediaStoreRow(applicationContext, source)
        val placed = placeOptimized(encodeFile, dest)
        if (!placed) return OptimizeResult.FAILED to 0L
        applyFileTimes(dest, dates)
        restoreMediaStoreDates(applicationContext, dest, dates)
        return OptimizeResult.OPTIMIZED to (originalSize - dest.length()).coerceAtLeast(0L)
    }

    private fun placeOptimized(
        temp: File,
        dest: File,
    ): Boolean {
        if (temp.renameTo(dest)) return true
        return try {
            java.nio.file.Files
                .move(temp.toPath(), dest.toPath())
            true
        } catch (e: IOException) {
            Log.status(TAG_OPTIMIZE_WORKER, "could not place optimized ${dest.name}", e)
            false
        }
    }

    /** Encodes [source] beside itself; returns the produced file, or null when it cannot be encoded. */
    private suspend fun encodeToTemp(
        source: File,
        temp: File,
        kind: OptimizeKind,
    ): File? =
        when (kind) {
            OptimizeKind.IMAGES -> if (encodeImageAsAvif(source, temp)) temp else null
            OptimizeKind.VIDEOS -> VideoAv1Transcoder.transcode(source, temp) { }
            OptimizeKind.AUDIO -> if (AudioOpusTranscoder.transcode(source, temp)) temp else null
        }

    private fun encodeImageAsAvif(
        source: File,
        dest: File,
    ): Boolean {
        if (Build.VERSION.SDK_INT < AVIF_MIN_SDK) {
            Log.status(TAG_OPTIMIZE_WORKER, "AVIF requires API $AVIF_MIN_SDK")
            return false
        }
        var bitmap: Bitmap? = null
        return try {
            val decoded =
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                }
            bitmap = decoded
            // AVIF exists only on API 34+; valueOf avoids a direct NewApi field reference.
            val avifFormat =
                runCatching { Bitmap.CompressFormat.valueOf("AVIF") }.getOrNull()
                    ?: return false
            FileOutputStream(dest).use { out ->
                decoded.compress(avifFormat, AVIF_QUALITY, out)
            }
        } catch (e: IOException) {
            Log.status(TAG_OPTIMIZE_WORKER, "AVIF encode failed for ${source.name}", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status(TAG_OPTIMIZE_WORKER, "AVIF encode rejected for ${source.name}", e)
            false
        } catch (e: SecurityException) {
            Log.status(TAG_OPTIMIZE_WORKER, "AVIF encode denied for ${source.name}", e)
            false
        } catch (e: IllegalStateException) {
            Log.status(TAG_OPTIMIZE_WORKER, "AVIF encode state error for ${source.name}", e)
            false
        } finally {
            bitmap?.recycle()
        }
    }

    private fun reportOutcome(outcome: Outcome) {
        val ctx = applicationContext
        when {
            outcome.optimized > 0 -> {
                val saved = Formatter.formatShortFileSize(ctx, outcome.savedBytes.coerceAtLeast(0L))
                AppMessages.show(
                    ctx.resources.getQuantityString(
                        R.plurals.optimized_saved_n,
                        outcome.optimized,
                        outcome.optimized,
                        saved,
                    ),
                )
            }
            outcome.failed > 0 && outcome.optimized == 0 -> {
                AppMessages.show(ctx.getString(R.string.optimize_failed))
            }
            else -> {
                AppMessages.show(ctx.getString(R.string.optimize_nothing_to_save))
            }
        }
    }
}
