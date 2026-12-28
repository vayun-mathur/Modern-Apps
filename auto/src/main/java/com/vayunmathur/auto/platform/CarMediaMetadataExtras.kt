package com.vayunmathur.auto.platform

import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand

/** Parsed Android Auto `MediaConstants` extras for one media item. */
internal data class CarMediaExtras(
    val groupTitle: String? = null,
    val preferGrid: Boolean? = null,
    val isExplicit: Boolean = false,
    val isDownloaded: Boolean = false,
)

/**
 * Android Auto `MediaConstants` extra parsers and custom-action / Up Next queue
 * extractors shared by [CarMediaBrowserHost] and [MediaPlaybackMonitor].
 */
internal object CarMediaMetadataExtras {
    const val EXTRA_CONTENT_STYLE_GROUP_TITLE_HINT = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT"
    const val EXTRA_CONTENT_STYLE_SINGLE_ITEM_HINT = "android.media.browse.CONTENT_STYLE_SINGLE_ITEM_HINT"
    const val EXTRA_CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
    const val EXTRA_CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
    const val EXTRA_IS_EXPLICIT = "android.media.IS_EXPLICIT"
    const val EXTRA_DOWNLOAD_STATUS = "android.media.extra.DOWNLOAD_STATUS"

    const val CONTENT_STYLE_LIST_ITEM = 1
    const val CONTENT_STYLE_GRID_ITEM = 2
    const val CONTENT_STYLE_CATEGORY_LIST_ITEM = 3
    const val CONTENT_STYLE_CATEGORY_GRID_ITEM = 4
    const val DOWNLOAD_STATUS_DOWNLOADED = 2L

    const val SYNTHETIC_ACTION_SHUFFLE = "ma_auto.shuffle"
    const val SYNTHETIC_ACTION_REPEAT = "ma_auto.repeat"

    private const val MAX_CUSTOM_ACTIONS = 4
    private const val MAX_QUEUE_ITEMS = 24

    /** Parses Android Auto `MediaConstants` extras on one browse/playable item. */
    fun parseItemExtras(
        extras: Bundle?,
        isBrowsable: Boolean,
        inheritedPreferGrid: Boolean? = null,
    ): CarMediaExtras {
        if (extras == null) {
            return CarMediaExtras(preferGrid = inheritedPreferGrid)
        }
        val groupTitle =
            runCatching { extras.getString(EXTRA_CONTENT_STYLE_GROUP_TITLE_HINT) }
                .getOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val singleStyle = readIntOrNull(extras, EXTRA_CONTENT_STYLE_SINGLE_ITEM_HINT)
        val kindKey = if (isBrowsable) EXTRA_CONTENT_STYLE_BROWSABLE_HINT else EXTRA_CONTENT_STYLE_PLAYABLE_HINT
        val kindStyle = readIntOrNull(extras, kindKey)
        val preferGrid = styleValueToGrid(singleStyle ?: kindStyle) ?: inheritedPreferGrid
        val isExplicit = readLongOrNull(extras, EXTRA_IS_EXPLICIT) == 1L
        val isDownloaded = readLongOrNull(extras, EXTRA_DOWNLOAD_STATUS) == DOWNLOAD_STATUS_DOWNLOADED
        return CarMediaExtras(
            groupTitle = groupTitle,
            preferGrid = preferGrid,
            isExplicit = isExplicit,
            isDownloaded = isDownloaded,
        )
    }

    /** Extracts a folder or root bundle's content-style hint for its browsable or playable children. */
    fun extractFolderGridHint(
        extras: Bundle?,
        forBrowsable: Boolean,
    ): Boolean? {
        if (extras == null) return null
        val key = if (forBrowsable) EXTRA_CONTENT_STYLE_BROWSABLE_HINT else EXTRA_CONTENT_STYLE_PLAYABLE_HINT
        return styleValueToGrid(readIntOrNull(extras, key))
    }

    /** Maps an Android Auto content style constant (`1..4`) to grid (`true`), list (`false`), or unknown (`null`). */
    fun styleValueToGrid(value: Int?): Boolean? =
        when (value) {
            CONTENT_STYLE_GRID_ITEM, CONTENT_STYLE_CATEGORY_GRID_ITEM -> true
            CONTENT_STYLE_LIST_ITEM, CONTENT_STYLE_CATEGORY_LIST_ITEM -> false
            else -> null
        }

    /** Returns true when [extras] carries `android.media.IS_EXPLICIT == 1`. */
    fun isExplicitExtra(extras: Bundle?): Boolean = extras != null && readLongOrNull(extras, EXTRA_IS_EXPLICIT) == 1L

    /** Extracts up to 4 custom playback actions from a Media3 [MediaController]. */
    fun extractMedia3CustomActions(controller: MediaController): List<CarMediaCustomAction> {
        val out = mutableListOf<CarMediaCustomAction>()
        val seenIds = hashSetOf<String>()
        runCatching {
            for (button in controller.customLayout) {
                val cmd = button.sessionCommand ?: continue
                if (cmd.commandCode != SessionCommand.COMMAND_CODE_CUSTOM) continue
                val id = cmd.customAction.takeIf { it.isNotBlank() } ?: continue
                if (!seenIds.add(id)) continue
                val label = button.displayName.toString().ifBlank { id }
                out +=
                    CarMediaCustomAction(
                        id = id,
                        label = label,
                        iconHint = inferMediaActionIcon(id, label),
                    )
                if (out.size >= MAX_CUSTOM_ACTIONS) return out
            }
        }
        val hasShuffle = out.any { it.iconHint == CarMediaActionIcon.SHUFFLE }
        if (!hasShuffle &&
            out.size < MAX_CUSTOM_ACTIONS &&
            runCatching { controller.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE) }.getOrDefault(false)
        ) {
            val active = runCatching { controller.shuffleModeEnabled }.getOrDefault(false)
            out +=
                CarMediaCustomAction(
                    id = SYNTHETIC_ACTION_SHUFFLE,
                    label = "Shuffle",
                    iconHint = CarMediaActionIcon.SHUFFLE,
                    active = active,
                )
        }
        val hasRepeat =
            out.any {
                it.iconHint == CarMediaActionIcon.REPEAT ||
                    it.iconHint == CarMediaActionIcon.REPEAT_ONE
            }
        if (!hasRepeat &&
            out.size < MAX_CUSTOM_ACTIONS &&
            runCatching { controller.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE) }.getOrDefault(false)
        ) {
            val mode = runCatching { controller.repeatMode }.getOrDefault(Player.REPEAT_MODE_OFF)
            out +=
                CarMediaCustomAction(
                    id = SYNTHETIC_ACTION_REPEAT,
                    label = "Repeat",
                    iconHint =
                        if (mode == Player.REPEAT_MODE_ONE) {
                            CarMediaActionIcon.REPEAT_ONE
                        } else {
                            CarMediaActionIcon.REPEAT
                        },
                    active = mode != Player.REPEAT_MODE_OFF,
                )
        }
        return out
    }

    /** Extracts up to 24 Up Next queue items and the active index from a Media3 [Player] timeline. */
    fun extractMedia3Queue(player: Player): Pair<List<CarMediaQueueItem>, Int> =
        runCatching {
            val timeline = player.currentTimeline
            val count = timeline.windowCount
            if (count <= 1) return@runCatching emptyList<CarMediaQueueItem>() to -1
            val currentIdx = player.currentMediaItemIndex.coerceIn(0, count - 1)
            val start = (currentIdx - 2).coerceAtLeast(0)
            val end = (start + MAX_QUEUE_ITEMS).coerceAtMost(count)
            val window = Timeline.Window()
            val items = ArrayList<CarMediaQueueItem>(end - start)
            for (i in start until end) {
                timeline.getWindow(i, window)
                val meta = window.mediaItem.mediaMetadata
                val title =
                    listOf(meta.displayTitle, meta.title)
                        .firstNotNullOfOrNull { it?.toString()?.takeIf(String::isNotBlank) }
                        ?: window.mediaItem.mediaId.ifBlank { "Track ${i + 1}" }
                val subtitle =
                    listOf(meta.artist, meta.albumArtist, meta.subtitle)
                        .firstNotNullOfOrNull { it?.toString()?.takeIf(String::isNotBlank) }
                items +=
                    CarMediaQueueItem(
                        index = i,
                        mediaId = window.mediaItem.mediaId.ifBlank { "q-$i" },
                        title = title,
                        subtitle = subtitle,
                        active = i == currentIdx,
                        queueId = i.toLong(),
                    )
            }
            items to currentIdx
        }.getOrDefault(emptyList<CarMediaQueueItem>() to -1)

    /** Extracts up to 4 custom playback actions from a platform [PlaybackState]. */
    fun extractPlatformCustomActions(state: PlaybackState?): List<CarMediaCustomAction> {
        val raw = state?.customActions ?: return emptyList()
        return raw
            .mapNotNull { action ->
                val id = action.action?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val label = action.name?.toString()?.takeIf { it.isNotBlank() } ?: id
                CarMediaCustomAction(
                    id = id,
                    label = label,
                    iconHint = inferMediaActionIcon(id, label),
                )
            }.take(MAX_CUSTOM_ACTIONS)
    }

    /** Extracts up to 24 Up Next queue items and the active index from a platform [MediaSession.QueueItem] list. */
    fun extractPlatformQueue(
        queue: List<MediaSession.QueueItem>?,
        activeQueueId: Long,
    ): Pair<List<CarMediaQueueItem>, Int> {
        if (queue.isNullOrEmpty() || queue.size <= 1) return emptyList<CarMediaQueueItem>() to -1
        val activePos = queue.indexOfFirst { it.queueId == activeQueueId }
        val start = if (activePos >= 0) (activePos - 2).coerceAtLeast(0) else 0
        val end = (start + MAX_QUEUE_ITEMS).coerceAtMost(queue.size)
        val items = ArrayList<CarMediaQueueItem>(end - start)
        for (i in start until end) {
            val q = queue[i]
            val desc = q.description
            val title = desc?.title?.toString()?.takeIf { it.isNotBlank() } ?: "Track ${i + 1}"
            val subtitle = desc?.subtitle?.toString()?.takeIf { it.isNotBlank() }
            items +=
                CarMediaQueueItem(
                    index = i,
                    mediaId = desc?.mediaId?.takeIf { it.isNotBlank() } ?: "pq-${q.queueId}",
                    title = title,
                    subtitle = subtitle,
                    active = i == activePos,
                    queueId = q.queueId,
                )
        }
        return items to activePos
    }

    /** Dispatches a custom action (including synthetic shuffle/repeat) to a Media3 [MediaController]. */
    fun dispatchMedia3CustomAction(
        controller: MediaController,
        actionId: String,
    ) {
        runCatching {
            when (actionId) {
                SYNTHETIC_ACTION_SHUFFLE -> controller.shuffleModeEnabled = !controller.shuffleModeEnabled
                SYNTHETIC_ACTION_REPEAT -> {
                    controller.repeatMode =
                        when (controller.repeatMode) {
                            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                            else -> Player.REPEAT_MODE_OFF
                        }
                }
                else -> controller.sendCustomCommand(SessionCommand(actionId, Bundle.EMPTY), Bundle.EMPTY)
            }
        }
    }

    private fun readIntOrNull(
        bundle: Bundle,
        key: String,
    ): Int? {
        if (!bundle.containsKey(key)) return null
        return runCatching {
            val v = bundle.getInt(key, Int.MIN_VALUE)
            if (v != Int.MIN_VALUE) v else bundle.getLong(key, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.toInt()
        }.getOrNull()
    }

    private fun readLongOrNull(
        bundle: Bundle,
        key: String,
    ): Long? {
        if (!bundle.containsKey(key)) return null
        return runCatching {
            val l = bundle.getLong(key, Long.MIN_VALUE)
            if (l != Long.MIN_VALUE) {
                l
            } else {
                bundle.getInt(key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }?.toLong()
            }
        }.getOrNull()
    }
}
