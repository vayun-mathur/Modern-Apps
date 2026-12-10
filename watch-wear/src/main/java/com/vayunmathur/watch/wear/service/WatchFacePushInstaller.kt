package com.vayunmathur.watch.wear.service

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.wear.watchfacepush.WatchFacePushManager
import androidx.wear.watchfacepush.WatchFacePushManagerFactory
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.watchfaces.PushFace
import com.vayunmathur.library.wearlink.watchfaces.PushFaces
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Watch Face Push delivery for the faces in `watch-faces/`.
 *
 * Faces are added only from the phone Watch app: it sends a
 * `PUSH_FACE` request over the `watchfaces` conduit and this
 * installer pushes the named face. The APKs are not installed as
 * standalone packages: the Push API
 * (`androidx.wear.watchfacepush`) requires packages named
 * `com.vayunmathur.watch.watchfacepush.<name>` and a validation
 * token bound to the exact APK bytes. Both ship with this app: the
 * APKs and `tokens.json` are bundled from `watch-faces/apks/` at
 * build time (see `watch-wear/build.gradle.kts`). A pushed face
 * appears in the system face carousel; nothing is set active here.
 */
object WatchFacePushInstaller {
    private const val TAG = "WatchFacePushInstaller"
    private const val TOKENS_ASSET = "tokens.json"
    private val pushMutex = Mutex()

    /** Add [slug]'s face, or update its existing slot when outdated. False when unsupported/unknown. */
    suspend fun pushFace(context: Context, slug: String): Boolean = pushMutex.withLock {
        if (!WatchFacePushManagerFactory.isSupported()) return@withLock false
        val face = PushFaces.bySlug(slug) ?: return@withLock false
        val manager = WatchFacePushManagerFactory.createWatchFacePushManager(context)
        val token = readTokens(context).optString(face.apkAsset).takeIf { it.isNotEmpty() }
            ?: run {
                Log.error(TAG, "No validation token for ${face.apkAsset}; rebuild watch-faces/apks")
                error("No validation token for ${face.apkAsset}; rebuild watch-faces/apks")
            }
        val file = copyAssetToTemp(context, face)
        try {
            val bundledApkVersion = readArchiveVersionCode(context, file)
            val listResponse = manager.listWatchFaces()
            val existing = listResponse.installedWatchFaceDetails
                .firstOrNull { it.packageName == face.packageName }
            if (existing != null && bundledApkVersion != null && existing.versionCode >= bundledApkVersion) {
                return@withLock true
            }
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                if (existing != null) {
                    manager.updateWatchFace(existing.slotId, fd, token)
                    return@use
                }
                try {
                    manager.addWatchFace(fd, token)
                } catch (e: WatchFacePushManager.AddWatchFaceException) {
                    if (e.errorCode != WatchFacePushManager.AddWatchFaceException.ERROR_SLOT_LIMIT_REACHED) {
                        Log.error(TAG, "addWatchFace failed for ${face.slug} (errorCode=${e.errorCode})", e)
                        throw e
                    }
                    // Re-query slots after slot-limit failure to avoid evicting a stale entry.
                    // Default isWatchFaceActive failures to true (active) so we never evict the active face.
                    val currentFaces = manager.listWatchFaces().installedWatchFaceDetails
                    val replace = currentFaces.firstOrNull { detail ->
                        val active = try {
                            manager.isWatchFaceActive(detail.packageName)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (err: Exception) {
                            Log.status(TAG, "isWatchFaceActive failed for ${detail.packageName}", err)
                            true
                        }
                        !active
                    } ?: run {
                        Log.error(TAG, "Slot limit reached for ${face.slug} and no inactive face can be evicted", e)
                        throw e
                    }
                    // The first fd was consumed by the failed add; reopen.
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd2 ->
                        manager.updateWatchFace(replace.slotId, fd2, token)
                    }
                }
            }
            true
        } finally {
            file.delete()
        }
    }

    private fun readArchiveVersionCode(context: Context, apkFile: File): Long? {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        }
        return info?.longVersionCode
    }

    private fun readTokens(context: Context): JSONObject {
        val json = context.assets.open(TOKENS_ASSET).bufferedReader().use { it.readText() }
        return JSONObject(json)
    }

    private fun copyAssetToTemp(context: Context, face: PushFace): File {
        val dir = File(context.cacheDir, "watchfaces").apply { mkdirs() }
        val file = File.createTempFile("push_${face.slug}_", ".apk", dir)
        try {
            context.assets.open(face.apkAsset).use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            return file
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }
}
