package com.vayunmathur.watch.platform

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.DrawableRes
import androidx.collection.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.vayunmathur.watch.R

/**
 * Preview art for the Watch app's own faces, from this app's own
 * bundled resources.
 *
 * The phone Watch app ships the same preview vectors as the watch
 * face provider (identical own redraws in `res/drawable/face_*_preview`),
 * keyed by face service simple class name, so the phone face list can
 * show real preview art without asking the watch to send image bytes
 * over the conduit. Faces from other providers have no bundled art
 * here and render with a label-only row.
 */
object FacePreviews {
    private const val DEFAULT_PREVIEW_SIZE_PX = 192
    private const val PREVIEW_CACHE_MAX_ENTRIES = 64

    private val imageCache = LruCache<String, ImageBitmap>(PREVIEW_CACHE_MAX_ENTRIES)

    /** Bundled preview drawable for a face service [simpleClassName], or 0 when not one of ours. */
    @DrawableRes
    fun previewRes(simpleClassName: String): Int =
        when (simpleClassName) {
            "AnalogWatchFaceService" -> R.drawable.face_analog_preview
            "PilotWatchFaceService" -> R.drawable.face_pilot_preview
            "ConcentricWatchFaceService" -> R.drawable.face_concentric_preview
            "DigitalBoldWatchFaceService" -> R.drawable.face_digital_bold_preview
            "ModularWatchFaceService" -> R.drawable.face_modular_preview
            "AnalogArcsWatchFaceService" -> R.drawable.face_analog_arcs_preview
            "AnalogBoldWatchFaceService" -> R.drawable.face_analog_bold_preview
            "PilotBoldWatchFaceService" -> R.drawable.face_pilot_bold_preview
            "AdventureWatchFaceService" -> R.drawable.face_adventure_preview
            "FieldWatchFaceService" -> R.drawable.face_field_preview
            "ExpeditionWatchFaceService" -> R.drawable.face_expedition_preview
            "PacificWatchFaceService" -> R.drawable.face_pacific_preview
            "ChronographWatchFaceService" -> R.drawable.face_chronograph_preview
            "VistaWatchFaceService" -> R.drawable.face_vista_preview
            "LargeScaleWatchFaceService" -> R.drawable.face_large_scale_preview
            "BoldUtilityWatchFaceService" -> R.drawable.face_bold_utility_preview
            "RevealWatchFaceService" -> R.drawable.face_reveal_preview
            "PrimeWatchFaceService" -> R.drawable.face_prime_preview
            "CorsaWatchFaceService" -> R.drawable.face_corsa_preview
            "RotationWatchFaceService" -> R.drawable.face_rotation_preview
            "CreateWatchFaceService" -> R.drawable.face_create_preview
            "ActiveWatchFaceService" -> R.drawable.face_active_preview
            "BedtimeWatchFaceService" -> R.drawable.face_bedtime_preview
            "DowntimeWatchFaceService" -> R.drawable.face_downtime_preview
            "SchoolWatchFaceService" -> R.drawable.face_school_preview
            "TrackWatchFaceService" -> R.drawable.face_track_preview
            "TimeInTimeWatchFaceService" -> R.drawable.face_time_in_time_preview
            "AbstractWatchFaceService" -> R.drawable.face_abstract_preview
            "ArtsCultureWatchFaceService" -> R.drawable.face_arts_culture_preview
            "ColorformWatchFaceService" -> R.drawable.face_colorform_preview
            "ShapesWatchFaceService" -> R.drawable.face_shapes_preview
            "InkWatchFaceService" -> R.drawable.face_ink_preview
            "WeaveWatchFaceService" -> R.drawable.face_weave_preview
            "CurryWatchFaceService" -> R.drawable.face_curry_preview
            else -> 0
        }

    /** Every own face service simple name with bundled preview art (34). */
    val ownFaceClassNames: List<String> =
        listOf(
            "AnalogWatchFaceService",
            "PilotWatchFaceService",
            "ConcentricWatchFaceService",
            "DigitalBoldWatchFaceService",
            "ModularWatchFaceService",
            "AnalogArcsWatchFaceService",
            "AnalogBoldWatchFaceService",
            "PilotBoldWatchFaceService",
            "AdventureWatchFaceService",
            "FieldWatchFaceService",
            "ExpeditionWatchFaceService",
            "PacificWatchFaceService",
            "ChronographWatchFaceService",
            "VistaWatchFaceService",
            "LargeScaleWatchFaceService",
            "BoldUtilityWatchFaceService",
            "RevealWatchFaceService",
            "PrimeWatchFaceService",
            "CorsaWatchFaceService",
            "RotationWatchFaceService",
            "CreateWatchFaceService",
            "ActiveWatchFaceService",
            "BedtimeWatchFaceService",
            "DowntimeWatchFaceService",
            "SchoolWatchFaceService",
            "TrackWatchFaceService",
            "TimeInTimeWatchFaceService",
            "AbstractWatchFaceService",
            "ArtsCultureWatchFaceService",
            "ColorformWatchFaceService",
            "ShapesWatchFaceService",
            "InkWatchFaceService",
            "WeaveWatchFaceService",
            "CurryWatchFaceService",
        )

    /** Decode the bundled preview for [simpleClassName] at [sizePx]; null when not one of ours. */
    fun loadPreviewBitmap(
        context: Context,
        simpleClassName: String,
        sizePx: Int = DEFAULT_PREVIEW_SIZE_PX,
    ): Bitmap? {
        val res = previewRes(simpleClassName)
        if (res == 0) return null
        return runCatching {
            context.resources.getDrawable(res, null)?.toBitmap(sizePx, sizePx)
        }.getOrNull()
    }

    /**
     * Decode and cache the bundled preview [ImageBitmap] for [simpleClassName] at [sizePx].
     *
     * Shared across installed and addable face lists so each vector is rasterized at most once.
     */
    fun loadPreviewImageBitmap(
        context: Context,
        simpleClassName: String,
        sizePx: Int = DEFAULT_PREVIEW_SIZE_PX,
    ): ImageBitmap? {
        if (previewRes(simpleClassName) == 0) return null
        return getOrPutCached(imageCache, cacheKey(simpleClassName, sizePx)) {
            loadPreviewBitmap(context, simpleClassName, sizePx)?.asImageBitmap()
        }
    }

    internal fun cacheKey(
        simpleClassName: String,
        sizePx: Int = DEFAULT_PREVIEW_SIZE_PX,
    ): String = "$simpleClassName:$sizePx"

    internal fun <V : Any> getOrPutCached(
        cache: LruCache<String, V>,
        key: String,
        decode: () -> V?,
    ): V? {
        synchronized(cache) {
            cache[key]?.let { return it }
        }
        val decoded = decode() ?: return null
        synchronized(cache) {
            cache[key]?.let { return it }
            cache.put(key, decoded)
        }
        return decoded
    }
}
