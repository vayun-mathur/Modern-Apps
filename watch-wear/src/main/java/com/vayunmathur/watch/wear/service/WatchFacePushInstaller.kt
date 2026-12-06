package com.vayunmathur.watch.wear.service

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.wear.watchfacepush.WatchFacePushManager
import androidx.wear.watchfacepush.WatchFacePushManagerFactory
import com.vayunmathur.library.wearlink.watchfaces.PushFace
import com.vayunmathur.library.wearlink.watchfaces.PushFaces
import java.io.File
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
    private const val TOKENS_ASSET = "tokens.json"

    /** Add [slug]'s face, or update its existing slot when outdated. False when unsupported/unknown. */
    suspend fun pushFace(context: Context, slug: String): Boolean {
        if (!WatchFacePushManagerFactory.isSupported()) return false
        val face = PushFaces.bySlug(slug) ?: return false
        val manager = WatchFacePushManagerFactory.createWatchFacePushManager(context)
        val listResponse = manager.listWatchFaces()
        val existing = listResponse.installedWatchFaceDetails
            .firstOrNull { it.packageName == face.packageName }
        val bundledVersion = context.packageManager
            .getPackageInfo(context.packageName, 0).longVersionCode
        if (existing != null && existing.versionCode >= bundledVersion) return true
        val token = readTokens(context).optString(face.apkAsset).takeIf { it.isNotEmpty() }
            ?: error("No validation token for ${face.apkAsset}; rebuild watch-faces/apks")
        val file = copyAsset(context, face)
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            if (existing != null) {
                manager.updateWatchFace(existing.slotId, fd, token)
                return@use
            }
            try {
                manager.addWatchFace(fd, token)
            } catch (e: WatchFacePushManager.AddWatchFaceException) {
                if (e.errorCode != WatchFacePushManager.AddWatchFaceException.ERROR_SLOT_LIMIT_REACHED) throw e
                // Per-app Push slots are few: adding a new face
                // replaces the oldest pushed face that is not active,
                // so an Add from the phone always lands in the carousel.
                val replace = listResponse.installedWatchFaceDetails
                    .firstOrNull {
                        runCatching { !manager.isWatchFaceActive(it.packageName) }.getOrDefault(true)
                    } ?: listResponse.installedWatchFaceDetails.firstOrNull()
                    ?: throw e
                // The first fd was consumed by the failed add; reopen.
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd2 ->
                    manager.updateWatchFace(replace.slotId, fd2, token)
                }
            }
        }
        return true
    }

    private fun readTokens(context: Context): JSONObject {
        val json = context.assets.open(TOKENS_ASSET).bufferedReader().use { it.readText() }
        return JSONObject(json)
    }

    private fun copyAsset(context: Context, face: PushFace): File {
        val dir = File(context.cacheDir, "watchfaces").apply { mkdirs() }
        val file = File(dir, face.apkAsset)
        context.assets.open(face.apkAsset).use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        return file
    }
}
