package com.vayunmathur.music.service.car

import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.Row
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.MediaItem
import com.vayunmathur.music.R
import com.vayunmathur.music.service.MusicCarArtwork
import com.vayunmathur.music.service.MusicLibraryTree

/**
 * Row, cover-art grid tile, and action builders for [MusicCarBrowseScreen].
 */
internal object MusicCarBrowseItems {
    @Suppress("DEPRECATION")
    fun coverTiles(
        carContext: CarContext,
        tree: MusicLibraryTree,
        items: List<MediaItem>,
        onBrowse: (String) -> Unit,
    ): List<GridItem> =
        items.mapNotNull { item ->
            val meta = item.mediaMetadata
            if (meta.isBrowsable != true) return@mapNotNull null
            val uris = tree.artworkUrisForNode(item.mediaId)
            val icon = MusicCarArtwork.carIconFor(carContext, item, collageUris = uris)
            val count = tree.childCount(item.mediaId)
            val subtitle =
                meta.artist?.toString()?.takeIf { it.isNotBlank() }
                    ?: if (count >
                        0
                    ) {
                        carContext.resources.getQuantityString(R.plurals.car_item_count, count, count)
                    } else {
                        null
                    }
            GridItem
                .Builder()
                .setTitle(meta.title?.toString() ?: "Unknown")
                .apply { subtitle?.let { setText(it) } }
                .setImage(icon, GridItem.IMAGE_TYPE_LARGE)
                .setOnClickListener { onBrowse(item.mediaId) }
                .build()
        }

    @Suppress("DEPRECATION")
    fun songRow(
        carContext: CarContext,
        tree: MusicLibraryTree,
        item: MediaItem,
        onBrowse: (String) -> Unit,
        onPlay: (String) -> Unit,
    ): Row? {
        val meta = item.mediaMetadata
        val browsable = meta.isBrowsable == true
        val playable = !browsable && meta.isPlayable == true
        if (!browsable && !playable) return null
        val row =
            Row
                .Builder()
                .setTitle(meta.title?.toString() ?: "Unknown")
        val subtitle =
            listOfNotNull(
                meta.artist?.toString()?.takeIf { it.isNotBlank() },
                meta.albumTitle?.toString()?.takeIf { it.isNotBlank() },
            ).joinToString(" · ").takeIf { it.isNotBlank() }
        subtitle?.let { row.addText(it) }
        if (browsable) {
            val count = tree.childCount(item.mediaId)
            if (count > 0) {
                row.addText(carContext.resources.getQuantityString(R.plurals.car_item_count, count, count))
            }
        }
        if (playable || meta.artworkUri != null) {
            runCatching {
                row.setImage(MusicCarArtwork.carIconFor(carContext, item), Row.IMAGE_TYPE_SMALL)
            }
        }
        row.setBrowsable(browsable)
        if (browsable) {
            row.setOnClickListener { onBrowse(item.mediaId) }
        } else {
            row.setOnClickListener { onPlay(item.mediaId) }
        }
        return row.build()
    }

    @Suppress("DEPRECATION")
    fun playAllAction(
        carContext: CarContext,
        items: List<MediaItem>,
        onPlayAll: (List<String>) -> Unit,
    ): Action? {
        if (items.none { it.mediaMetadata.isPlayable == true && it.mediaMetadata.isBrowsable != true }) {
            return null
        }
        return Action
            .Builder()
            .setIcon(drawableIcon(carContext, R.drawable.ic_car_play))
            .setOnClickListener { onPlayAll(items.map { it.mediaId }) }
            .build()
    }

    fun drawableIcon(
        carContext: CarContext,
        @DrawableRes resId: Int,
    ): CarIcon = CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()

    fun playbackStatusSummary(controller: androidx.media3.common.Player): String {
        val stateLabel = if (controller.isPlaying) "Playing" else "Paused"
        val shuffleLabel = if (controller.shuffleModeEnabled) "Shuffle On" else "Shuffle Off"
        val repeatLabel =
            when (controller.repeatMode) {
                androidx.media3.common.Player.REPEAT_MODE_ONE -> "Repeat One"
                androidx.media3.common.Player.REPEAT_MODE_ALL -> "Repeat All"
                else -> "Repeat Off"
            }
        return "$stateLabel · $shuffleLabel · $repeatLabel"
    }

    @Suppress("DEPRECATION")
    fun shuffleIconAction(
        carContext: CarContext,
        player: androidx.media3.common.Player,
    ): Action =
        Action
            .Builder()
            .setIcon(
                CarIcon
                    .Builder(IconCompat.createWithResource(carContext, R.drawable.ic_car_shuffle))
                    .apply { if (player.shuffleModeEnabled) setTint(androidx.car.app.model.CarColor.PRIMARY) }
                    .build(),
            ).setOnClickListener { player.shuffleModeEnabled = !player.shuffleModeEnabled }
            .build()

    @Suppress("DEPRECATION")
    fun repeatIconAction(
        carContext: CarContext,
        player: androidx.media3.common.Player,
    ): Action =
        Action
            .Builder()
            .setIcon(
                CarIcon
                    .Builder(IconCompat.createWithResource(carContext, R.drawable.ic_car_repeat))
                    .apply {
                        if (player.repeatMode != androidx.media3.common.Player.REPEAT_MODE_OFF) {
                            setTint(androidx.car.app.model.CarColor.PRIMARY)
                        }
                    }.build(),
            ).setOnClickListener {
                player.repeatMode =
                    com.vayunmathur.music.platform
                        .nextRepeatMode(player.repeatMode)
            }.build()
}
