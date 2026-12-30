package com.vayunmathur.library.rageshake

import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.provider.Settings
import android.view.PixelCopy
import android.view.WindowManager
import androidx.annotation.WorkerThread
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.BreadcrumbBuffer
import com.vayunmathur.library.log.RageshakeContributors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal data class ExitReasonsSnapshot(
    val text: String,
    val hasCrashOrAnr: Boolean,
    val hasAnr: Boolean,
    val latestCrashOrAnrMillis: Long,
    val latestExitReason: Int? = null,
    val latestExitTimestampMillis: Long = 0L,
    val latestExitWasCrashOrAnr: Boolean = false,
)

/**
 * Zero-permission on-device diagnostic collectors for Rageshake v2.
 * Every collector is strictly bounded in time and bytes and never throws.
 */
internal object RageShakeCollectors {
    private const val MAX_SCREENSHOT_DIM = 1080
    private const val MAX_LOGCAT_BYTES = 256 * 1024
    private const val MAX_THREADS_BYTES = 128 * 1024
    private const val MAX_EXIT_TRACE_BYTES = 64 * 1024
    private const val LOGCAT_LINES = 1500
    private const val EXIT_REASON_COUNT = 10

    fun detectFormFactor(context: Context): String {
        val pm = context.packageManager
        return when {
            pm.hasSystemFeature(PackageManager.FEATURE_WATCH) -> "watch"
            pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) -> "tv"
            pm.hasSystemFeature("android.software.xr.api.spatial") -> "spatial"
            else -> "phone"
        }
    }

    /**
     * Capture the activity window before the report sheet opens. Returns null
     * when the window carries `FLAG_SECURE` or capture fails.
     */
    suspend fun captureScreenshot(activity: Activity?): ByteArray? {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return null
        val window = activity.window ?: return null
        val flags = window.attributes?.flags ?: 0
        if (flags and WindowManager.LayoutParams.FLAG_SECURE != 0) return null
        val decor = window.decorView
        val width = decor.width
        val height = decor.height
        if (width <= 0 || height <= 0) return null

        val rawBitmap =
            withTimeoutOrNull(1_500L) {
                suspendCancellableCoroutine<Bitmap?> { cont ->
                    runCatching {
                        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        PixelCopy.request(
                            window,
                            bmp,
                            { res ->
                                if (res == PixelCopy.SUCCESS) {
                                    if (cont.isActive) cont.resume(bmp) else bmp.recycle()
                                } else {
                                    bmp.recycle()
                                    if (cont.isActive) cont.resume(null)
                                }
                            },
                            Handler(Looper.getMainLooper()),
                        )
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            } ?: return null

        return withContext(Dispatchers.IO) { encodeScreenshotPng(rawBitmap) }
    }

    @WorkerThread
    private fun encodeScreenshotPng(rawBitmap: Bitmap): ByteArray? =
        runCatching {
            val scaled = scaleDown(rawBitmap)
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.PNG, 100, baos)
            if (scaled !== rawBitmap) scaled.recycle()
            rawBitmap.recycle()
            baos.toByteArray()
        }.getOrElse {
            runCatching { rawBitmap.recycle() }
            null
        }

    private fun scaleDown(bitmap: Bitmap): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= MAX_SCREENSHOT_DIM) return bitmap
        val ratio = MAX_SCREENSHOT_DIM.toFloat() / maxSide.toFloat()
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    fun collectUiStateJson(
        context: Context,
        activity: Activity?,
    ): String {
        val cfg = (activity ?: context).resources.configuration
        val dm = (activity ?: context).resources.displayMetrics
        val nightMode =
            when (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) {
                Configuration.UI_MODE_NIGHT_YES -> "dark"
                Configuration.UI_MODE_NIGHT_NO -> "light"
                else -> "unspecified"
            }
        val orientation =
            when (cfg.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> "landscape"
                Configuration.ORIENTATION_PORTRAIT -> "portrait"
                else -> "undefined"
            }
        val locales =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val list = cfg.locales
                (0 until list.size()).map { list[it].toLanguageTag() }
            } else {
                listOf(Locale.getDefault().toLanguageTag())
            }
        val multiWindow =
            if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                activity.isInMultiWindowMode
            } else {
                false
            }
        val routeStack = BreadcrumbBuffer.currentRouteStack()
        return buildString {
            append("{\n")
            append("  \"formFactor\": \"").append(RageShake.escapeJson(detectFormFactor(context))).append("\",\n")
            append(
                "  \"activity\": \"",
            ).append(RageShake.escapeJson(activity?.javaClass?.simpleName ?: "unknown")).append("\",\n")
            append("  \"routeStack\": [")
            routeStack.forEachIndexed { idx, r ->
                if (idx > 0) append(", ")
                append('"').append(RageShake.escapeJson(r)).append('"')
            }
            append("],\n")
            append("  \"screenWidthDp\": ").append(cfg.screenWidthDp).append(",\n")
            append("  \"screenHeightDp\": ").append(cfg.screenHeightDp).append(",\n")
            append("  \"density\": ").append(dm.density).append(",\n")
            append("  \"densityDpi\": ").append(dm.densityDpi).append(",\n")
            append("  \"fontScale\": ").append(cfg.fontScale).append(",\n")
            append("  \"orientation\": \"").append(orientation).append("\",\n")
            append("  \"nightMode\": \"").append(nightMode).append("\",\n")
            append("  \"multiWindow\": ").append(multiWindow).append(",\n")
            append("  \"locales\": [")
            locales.forEachIndexed { idx, loc ->
                if (idx > 0) append(", ")
                append('"').append(RageShake.escapeJson(loc)).append('"')
            }
            append("]\n")
            append("}\n")
        }
    }

    fun collectSystemJson(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
    ): String {
        val rt = Runtime.getRuntime()
        val jvmUsed = rt.totalMemory() - rt.freeMemory()
        val jvmMax = rt.maxMemory()
        val nativeUsed = runCatching { Debug.getNativeHeapAllocatedSize() }.getOrDefault(-1L)

        val memInfo = ActivityManager.MemoryInfo()
        val am = context.getSystemService(ActivityManager::class.java)
        runCatching { am?.getMemoryInfo(memInfo) }

        val filesFree = statFreeBytes(context.filesDir)
        val cacheFree = statFreeBytes(context.cacheDir)

        val dbSizes =
            runCatching {
                context
                    .databaseList()
                    .orEmpty()
                    .sorted()
                    .associateWith { name ->
                        runCatching { context.getDatabasePath(name)?.length() ?: -1L }.getOrDefault(-1L)
                    }
            }.getOrDefault(emptyMap())

        val (grantedPerms, deniedPerms) = collectPermissionSnapshot(context)
        val isMaos = runCatching { RageshakeContract.resolveSystemService(context) != null }.getOrDefault(false)
        val notificationsEnabled =
            runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)
        val canDrawOverlays = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
        val ignoringBatteryOpt =
            runCatching {
                context
                    .getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(context.packageName) ?: false
            }.getOrDefault(false)
        val canExactAlarm =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() ?: false
                }.getOrDefault(false)
            } else {
                true
            }

        var firstInstall = 0L
        var lastUpdate = 0L
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            firstInstall = info.firstInstallTime
            lastUpdate = info.lastUpdateTime
        }
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()

        return buildString {
            append("{\n")
            append("  \"isMaos\": ").append(isMaos).append(",\n")
            append("  \"uptimeMs\": ").append(RageshakeContributors.uptimeMs(nowMillis)).append(",\n")
            append(
                "  \"buildFingerprint\": \"",
            ).append(RageShake.escapeJson(Build.FINGERPRINT ?: "unknown")).append("\",\n")
            append("  \"abis\": [").append(abis.joinToString(", ") { "\"${RageShake.escapeJson(it)}\"" }).append("],\n")
            append("  \"firstInstallTimeMs\": ").append(firstInstall).append(",\n")
            append("  \"lastUpdateTimeMs\": ").append(lastUpdate).append(",\n")
            append("  \"memory\": {\n")
            append("    \"jvmUsedBytes\": ").append(jvmUsed).append(",\n")
            append("    \"jvmMaxBytes\": ").append(jvmMax).append(",\n")
            append("    \"nativeHeapBytes\": ").append(nativeUsed).append(",\n")
            append("    \"deviceAvailBytes\": ").append(memInfo.availMem).append(",\n")
            append("    \"deviceTotalBytes\": ").append(memInfo.totalMem).append(",\n")
            append("    \"lowMemory\": ").append(memInfo.lowMemory).append('\n')
            append("  },\n")
            append("  \"storage\": {\n")
            append("    \"filesDirFreeBytes\": ").append(filesFree).append(",\n")
            append("    \"cacheDirFreeBytes\": ").append(cacheFree).append(",\n")
            append("    \"databaseSizesBytes\": {")
            dbSizes.entries.forEachIndexed { idx, (name, sz) ->
                if (idx > 0) append(", ")
                append('"').append(RageShake.escapeJson(name)).append("\": ").append(sz)
            }
            append("}\n  },\n")
            append("  \"specialAccess\": {\n")
            append("    \"notificationsEnabled\": ").append(notificationsEnabled).append(",\n")
            append("    \"canDrawOverlays\": ").append(canDrawOverlays).append(",\n")
            append("    \"ignoringBatteryOptimizations\": ").append(ignoringBatteryOpt).append(",\n")
            append("    \"canScheduleExactAlarms\": ").append(canExactAlarm).append('\n')
            append("  },\n")
            append("  \"permissions\": {\n")
            append("    \"granted\": [")
                .append(
                    grantedPerms.joinToString(", ") {
                        "\"${RageShake.escapeJson(it)}\""
                    },
                ).append("],\n")
            append(
                "    \"denied\": [",
            ).append(deniedPerms.joinToString(", ") { "\"${RageShake.escapeJson(it)}\"" }).append("]\n")
            append("  }\n")
            append("}\n")
        }
    }

    @Suppress("DEPRECATION")
    private fun collectPermissionSnapshot(context: Context): Pair<List<String>, List<String>> =
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            val requested = info.requestedPermissions?.sorted().orEmpty()
            val granted = mutableListOf<String>()
            val denied = mutableListOf<String>()
            for (perm in requested) {
                if (ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED) {
                    granted += perm
                } else {
                    denied += perm
                }
            }
            granted to denied
        }.getOrDefault(emptyList<String>() to emptyList())

    private fun statFreeBytes(dir: File?): Long =
        runCatching {
            if (dir == null || !dir.exists()) -1L else StatFs(dir.absolutePath).availableBytes
        }.getOrDefault(-1L)

    fun collectExitReasons(context: Context): ExitReasonsSnapshot {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ExitReasonsSnapshot("", hasCrashOrAnr = false, hasAnr = false, latestCrashOrAnrMillis = 0L)
        }
        return runCatching {
            val am =
                context.getSystemService(ActivityManager::class.java)
                    ?: return ExitReasonsSnapshot("", false, false, 0L)
            val reasons = am.getHistoricalProcessExitReasons(null, 0, EXIT_REASON_COUNT)
            if (reasons.isEmpty()) {
                return ExitReasonsSnapshot("", false, false, 0L)
            }
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
            var hasCrashOrAnr = false
            var hasAnr = false
            var latestCrashTs = 0L
            var includedTrace = false
            val text =
                buildString {
                    for (info in reasons) {
                        val reasonName = exitReasonName(info.reason)
                        val isAnr = info.reason == ApplicationExitInfo.REASON_ANR
                        val isCrashOrAnr = isCrashOrAnrExitReason(info.reason)
                        if (isAnr) hasAnr = true
                        if (isCrashOrAnr) {
                            hasCrashOrAnr = true
                            if (info.timestamp > latestCrashTs) latestCrashTs = info.timestamp
                        }
                        append(fmt.format(Date(info.timestamp)))
                            .append(" pid=")
                            .append(info.pid)
                            .append(" reason=")
                            .append(reasonName)
                            .append(" status=")
                            .append(info.status)
                            .append(" importance=")
                            .append(info.importance)
                            .append(" pssKiB=")
                            .append(info.pss)
                            .append(" rssKiB=")
                            .append(info.rss)
                        info.description?.takeIf { it.isNotBlank() }?.let {
                            append(" desc=").append(it.replace('\n', ' '))
                        }
                        append('\n')
                        if (isCrashOrAnr && !includedTrace) {
                            val trace =
                                runCatching {
                                    info.traceInputStream?.use { stream ->
                                        val buf = ByteArray(MAX_EXIT_TRACE_BYTES)
                                        val read = stream.read(buf)
                                        if (read > 0) String(buf, 0, read, Charsets.UTF_8) else ""
                                    } ?: ""
                                }.getOrDefault("")
                            if (trace.isNotBlank()) {
                                includedTrace = true
                                append("--- trace ---\n")
                                append(trace)
                                if (!trace.endsWith('\n')) append('\n')
                                append("--- end trace ---\n")
                            }
                        }
                    }
                }
            val latestExit = reasons.maxByOrNull { it.timestamp }
            val latestExitReason = latestExit?.reason
            val latestExitTimestampMillis = latestExit?.timestamp ?: 0L
            val latestExitWasCrashOrAnr = latestExitReason != null && isCrashOrAnrExitReason(latestExitReason)
            ExitReasonsSnapshot(
                text = text,
                hasCrashOrAnr = hasCrashOrAnr,
                hasAnr = hasAnr,
                latestCrashOrAnrMillis = latestCrashTs,
                latestExitReason = latestExitReason,
                latestExitTimestampMillis = latestExitTimestampMillis,
                latestExitWasCrashOrAnr = latestExitWasCrashOrAnr,
            )
        }.getOrDefault(ExitReasonsSnapshot("", false, false, 0L))
    }

    internal fun isCrashOrAnrExitReason(reason: Int): Boolean =
        reason == ApplicationExitInfo.REASON_CRASH ||
            reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
            reason == ApplicationExitInfo.REASON_ANR

    private fun exitReasonName(reason: Int): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (reason) {
                ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
                ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                ApplicationExitInfo.REASON_CRASH -> "CRASH"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
                ApplicationExitInfo.REASON_ANR -> "ANR"
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
                ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE"
                ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
                ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
                ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
                ApplicationExitInfo.REASON_OTHER -> "OTHER"
                else -> "REASON_$reason"
            }
        } else {
            "REASON_$reason"
        }

    /** Capture own-PID logcat lines (no `READ_LOGS` permission required). */
    fun collectOwnLogcat(): String =
        runCatching {
            val pid = Process.myPid().toString()
            val proc =
                ProcessBuilder("logcat", "-d", "--pid=$pid", "-v", "threadtime", "-t", LOGCAT_LINES.toString())
                    .redirectErrorStream(true)
                    .start()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            proc.inputStream.use { input ->
                var total = 0
                while (total < MAX_LOGCAT_BYTES) {
                    val n = input.read(buf, 0, minOf(buf.size, MAX_LOGCAT_BYTES - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
            }
            if (!proc.waitFor(2_000L, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
            }
            out.toString(Charsets.UTF_8.name())
        }.getOrDefault("")

    /** Snapshot all live JVM thread stacks (main thread first). */
    fun collectThreads(): String =
        runCatching {
            val stacks = Thread.getAllStackTraces()
            val sorted =
                stacks.entries.sortedWith(
                    compareByDescending<Map.Entry<Thread, Array<StackTraceElement>>> { it.key.name == "main" }
                        .thenBy { it.key.name },
                )
            buildString {
                for ((thread, frames) in sorted) {
                    if (length >= MAX_THREADS_BYTES) {
                        append("...[truncated]\n")
                        break
                    }
                    append('"')
                        .append(thread.name)
                        .append("\" state=")
                        .append(thread.state)
                        .append('\n')
                    for (frame in frames) {
                        append("    at ").append(frame).append('\n')
                    }
                    append('\n')
                }
            }
        }.getOrDefault("")
}
