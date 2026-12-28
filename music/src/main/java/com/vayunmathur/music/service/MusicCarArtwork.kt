package com.vayunmathur.music.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.car.app.model.CarIcon
import androidx.collection.LruCache
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import com.vayunmathur.library.log.Log
import com.vayunmathur.music.R
import com.vayunmathur.music.platform.artworkBytes
import com.vayunmathur.music.platform.createCollageBitmap
import com.vayunmathur.music.platform.getThumbnail
import java.io.ByteArrayOutputStream

/**
 * Artwork and Android Auto `MediaConstants` helpers shared by [MusicLibraryTree],
 * [PlaybackService], and the Car App Library screens.
 *
 * Keeps a bounded in-memory LRU cache of compressed artwork bytes and decoded
 * bitmaps so Android Auto / MA Auto browse grids and Now Playing backdrops get
 * real cover art without repeatedly touching MediaStore on every template build.
 */
internal object MusicCarArtwork {
    private const val TAG = "MusicCarArtwork"
    private const val BYTES_CACHE_ENTRIES = 64
    private const val BITMAP_CACHE_ENTRIES = 48
    private const val JPEG_QUALITY = 85
    private const val COLLAGE_MAX_URIS = 4

    private val bytesCache = LruCache<String, ByteArray>(BYTES_CACHE_ENTRIES)
    private val bitmapCache = LruCache<String, Bitmap>(BITMAP_CACHE_ENTRIES)

    /**
     * Resolves bounded artwork bytes for [primaryUri] (falling back to [fallbackUri]),
     * caching hits in memory. Returns null when no cover art exists or in JVM tests
     * without real media files.
     */
    fun artworkBytesFor(
        context: Context,
        primaryUri: Uri?,
        fallbackUri: Uri? = null,
    ): ByteArray? {
        val key = "${primaryUri ?: ""}|${fallbackUri ?: ""}"
        if (key == "|") return null
        bytesCache[key]?.let { return it }

        val resolved =
            runCatching {
                val fromTrack =
                    primaryUri?.let { uri ->
                        artworkBytes(context, uri, fallbackUri)?.bytes
                    }
                fromTrack ?: fallbackUri?.let { uri ->
                    getThumbnail(context, uri)?.let(::encodeJpeg)
                }
            }.onFailure { error ->
                Log.status(TAG, "Artwork byte lookup failed for $primaryUri", error)
            }.getOrNull()

        if (resolved != null && resolved.isNotEmpty()) {
            bytesCache.put(key, resolved)
        }
        return resolved
    }

    /**
     * Resolves a thumbnail [Bitmap] for one or more cover art URIs (rendering a 2x2
     * collage when multiple URIs are supplied, e.g. for playlists).
     */
    fun thumbnailBitmap(
        context: Context,
        uris: List<Uri>,
    ): Bitmap? {
        val distinct = uris.distinct().take(COLLAGE_MAX_URIS)
        if (distinct.isEmpty()) return null
        val key = distinct.joinToString("|")
        bitmapCache[key]?.let { return it }

        val bitmap =
            runCatching {
                if (distinct.size > 1) {
                    val thumbs = distinct.mapNotNull { getThumbnail(context, it) }
                    when {
                        thumbs.size > 1 -> createCollageBitmap(context, distinct)
                        thumbs.size == 1 -> thumbs.first()
                        else -> null
                    }
                } else {
                    getThumbnail(context, distinct.first())
                }
            }.onFailure { error ->
                Log.status(TAG, "Thumbnail decode failed for $key", error)
            }.getOrNull()

        if (bitmap != null) {
            bitmapCache.put(key, bitmap)
        }
        return bitmap
    }

    /**
     * Builds a [CarIcon] for a browse item (album, playlist, or song), preferring
     * embedded artwork bytes -> decoded thumbnail/collage bitmap -> content URI ->
     * bundled gradient fallback drawable.
     */
    fun carIconFor(
        context: Context,
        item: MediaItem?,
        collageUris: List<Uri> = emptyList(),
        @DrawableRes fallbackDrawable: Int = R.drawable.car_sample_album_art,
    ): CarIcon {
        val meta = item?.mediaMetadata
        val embedded =
            meta?.artworkData?.takeIf { it.isNotEmpty() }?.let { bytes ->
                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                    .getOrNull()
                    ?.let { IconCompat.createWithBitmap(it) }
            }
        if (embedded != null) return CarIcon.Builder(embedded).build()

        val uris =
            if (collageUris.isNotEmpty()) {
                collageUris
            } else {
                listOfNotNull(meta?.artworkUri)
            }
        val bitmapIcon = thumbnailBitmap(context, uris)?.let { IconCompat.createWithBitmap(it) }
        if (bitmapIcon != null) return CarIcon.Builder(bitmapIcon).build()

        val contentIcon =
            meta?.artworkUri?.let { uri ->
                runCatching { IconCompat.createWithContentUri(uri) }.getOrNull()
            }
        return CarIcon
            .Builder(
                contentIcon ?: IconCompat.createWithResource(context, fallbackDrawable),
            ).build()
    }

    /** Builds standard Android Auto `MediaConstants` extras for browse & playable items. */
    @OptIn(UnstableApi::class)
    fun mediaStyleExtras(
        browsableStyle: Int? = null,
        playableStyle: Int? = null,
        singleStyle: Int? = null,
        groupTitle: String? = null,
        downloaded: Boolean = false,
    ): Bundle =
        Bundle().apply {
            browsableStyle?.let { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, it) }
            playableStyle?.let { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, it) }
            singleStyle?.let { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM, it) }
            groupTitle?.let { putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, it) }
            if (downloaded) {
                putLong(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS, MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED)
            }
        }

    private fun encodeJpeg(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        return out.toByteArray()
    }
}
