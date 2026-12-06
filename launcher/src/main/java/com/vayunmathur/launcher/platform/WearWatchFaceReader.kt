package com.vayunmathur.launcher.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.provider.Settings
import androidx.core.graphics.drawable.toBitmap
import com.vayunmathur.launcher.domain.WearWatchFace
import com.vayunmathur.launcher.domain.selectWearWatchFace

/** Installed faces plus the one the system hint identifies as selected (if any). */
data class WearWatchFaceSelection(
    val faces: List<WearWatchFace>,
    val selected: WearWatchFace?,
)

/**
 * Best-effort, read-only discovery of the user's selected watch face.
 *
 * What a third party CAN read (all public, no privileged permission):
 * every installed watch-face service via PackageManager (the
 * `android.service.wallpaper.WallpaperService` intent carrying the
 * `com.google.android.wearable.watchface.category.WATCH_FACE` category),
 * each face's label, and the preview drawable it declares in service
 * meta-data (`com.google.android.wearable.watchface.preview`, with the
 * `_circular` variant preferred on round watches). What it CANNOT read:
 * which face is currently selected. That state lives inside the
 * privileged watch-face runtime (Pixel Watch: `SysUiActivity` /
 * `com.google.wear.watchface.runtime`); there is no public
 * `WatchFaceMetadataClient`/`EditorSession` for another app's face, no
 * public `Settings.Secure` constant, and hosting another face's live
 * canvas is impossible — only the selected provider may draw, inside
 * the system host process.
 *
 * So the selection here is a hint match only: a small set of
 * undocumented secure/global keys that some builds mirror the current
 * face into are read opportunistically (plain `Settings` reads need no
 * permission), and [selectWearWatchFace] matches the value against the
 * enumerated faces. When no hint matches — the expected case on stock
 * Pixel Watch — [WearWatchFaceSelection.selected] stays null and the
 * home surface falls back to its own clock rather than guessing.
 */
object WearWatchFaceReader {

    private const val WATCH_FACE_CATEGORY = "com.google.android.wearable.watchface.category.WATCH_FACE"
    private const val META_PREVIEW = "com.google.android.wearable.watchface.preview"
    private const val META_PREVIEW_CIRCULAR = "com.google.android.wearable.watchface.preview_circular"

    /** Undocumented keys some builds mirror the selected face into. Hints only, never written. */
    private val HINT_KEYS = listOf(
        "selected_watch_face",
        "watch_face_id",
        "current_watch_face",
        "watchface_id",
        "selected_watchface",
    )

    fun load(context: Context): WearWatchFaceSelection {
        val faces = enumerateFaces(context)
        val hint = HINT_KEYS.firstNotNullOfOrNull { key ->
            runCatching { Settings.Secure.getString(context.contentResolver, key) }.getOrNull()
                ?: runCatching { Settings.Global.getString(context.contentResolver, key) }.getOrNull()
        }
        return WearWatchFaceSelection(faces, selectWearWatchFace(faces, hint))
    }

    /** Secure/global URIs whose change should re-run [load] (live follow of face changes). */
    fun hintUris(): List<android.net.Uri> = HINT_KEYS.flatMap { key ->
        listOf(Settings.Secure.getUriFor(key), Settings.Global.getUriFor(key))
    }

    private fun enumerateFaces(context: Context): List<WearWatchFace> {
        val pm = context.packageManager
        val intent = Intent("android.service.wallpaper.WallpaperService").addCategory(WATCH_FACE_CATEGORY)
        val services = runCatching {
            pm.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }.getOrDefault(emptyList())
        return services.mapNotNull { resolve ->
            val info = resolve.serviceInfo ?: return@mapNotNull null
            val meta = info.metaData
            val preview = when {
                meta == null -> 0
                meta.containsKey(META_PREVIEW_CIRCULAR) -> meta.getInt(META_PREVIEW_CIRCULAR)
                meta.containsKey(META_PREVIEW) -> meta.getInt(META_PREVIEW)
                else -> 0
            }
            WearWatchFace(
                packageName = info.packageName,
                className = info.name,
                label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(info.packageName),
                previewResourceId = preview,
            )
        }.distinctBy { it.packageName to it.className }
            .sortedBy { it.label.lowercase() }
    }

    /** The selected face's declared preview art, decoded from its own package. Null when none. */
    fun loadPreviewBitmap(context: Context, face: WearWatchFace, sizePx: Int = 454): Bitmap? {
        if (face.previewResourceId == 0) return null
        return runCatching {
            val resources = context.packageManager.getResourcesForApplication(face.packageName)
            @Suppress("DEPRECATION")
            val drawable = resources.getDrawable(face.previewResourceId, null) ?: return null
            drawable.toBitmap(sizePx, sizePx)
        }.getOrNull()
    }
}
