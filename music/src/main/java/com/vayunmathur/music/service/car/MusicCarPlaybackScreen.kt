package com.vayunmathur.music.service.car

import androidx.annotation.OptIn
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.Header
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.Player
import com.vayunmathur.library.log.Log
import com.vayunmathur.music.R
import com.vayunmathur.music.platform.togglePlayerPlayback
import com.vayunmathur.music.service.MusicCarArtwork

/**
 * Now playing screen for Android Auto and MA Auto.
 *
 * On API 8+ renders [androidx.car.app.media.model.MediaPlaybackTemplate] with
 * track title, artist/album subtitle, and Shuffle/Repeat header actions.
 * On API 1–7 (and inside the root Now Playing tab) renders a cover-art-rich
 * [PaneTemplate] with track metadata, Up Next preview, and Play/Pause/Prev/Next/
 * Shuffle/Repeat controls.
 */
class MusicCarPlaybackScreen(
    carContext: CarContext,
    private val state: MusicCarState,
) : Screen(carContext) {
    private companion object {
        const val MIN_API_MEDIA_TEMPLATE = 8
        const val MIN_API_MEDIA_STYLE = 9
    }

    private var attachedPlayer: Player? = null

    private val listener =
        object : Player.Listener {
            override fun onEvents(
                player: Player,
                events: Player.Events,
            ) {
                invalidate()
            }
        }

    private val onStateChanged: () -> Unit = {
        syncPlayerListener()
        invalidate()
    }

    init {
        syncPlayerListener()
        state.observe(onStateChanged)
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    state.unobserve(onStateChanged)
                    attachedPlayer?.removeListener(listener)
                    attachedPlayer = null
                }
            },
        )
    }

    private fun syncPlayerListener() {
        val current = state.controller
        if (current === attachedPlayer) return
        attachedPlayer?.removeListener(listener)
        current?.addListener(listener)
        attachedPlayer = current
    }

    @OptIn(ExperimentalCarApi::class)
    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        if (carContext.getCarAppApiLevel() >= MIN_API_MEDIA_TEMPLATE) {
            val player = state.controller
            val headerBuilder =
                Header
                    .Builder()
                    .setStartHeaderAction(Action.BACK)
                    .setTitle(nowPlayingTitle())
            nowPlayingSubtitle()?.let { headerBuilder.setSubtitle(it) }
            if (player != null) {
                runCatching {
                    headerBuilder.addEndHeaderAction(MusicCarBrowseItems.shuffleIconAction(carContext, player))
                    headerBuilder.addEndHeaderAction(MusicCarBrowseItems.repeatIconAction(carContext, player))
                }
            }
            val builder =
                androidx.car.app.media.model.MediaPlaybackTemplate
                    .Builder()
                    .setHeader(headerBuilder.build())
            if (carContext.getCarAppApiLevel() >= MIN_API_MEDIA_STYLE) {
                runCatching {
                    builder.setStyle(
                        androidx.car.app.media.model.MediaPlaybackStyle
                            .Builder()
                            .build(),
                    )
                }.onFailure { Log.status("MusicCarPlaybackScreen", "MediaPlaybackStyle unavailable", it) }
            }
            return builder.build()
        }
        return buildCarPlaybackPane(carContext = carContext, controller = state.controller)
    }

    private fun nowPlayingTitle(): String {
        val meta = state.controller?.currentMediaItem?.mediaMetadata
        return meta?.title?.toString()?.takeIf { it.isNotBlank() } ?: "Now playing"
    }

    private fun nowPlayingSubtitle(): String? {
        val meta = state.controller?.currentMediaItem?.mediaMetadata ?: return null
        return listOfNotNull(
            meta.artist?.toString()?.takeIf { it.isNotBlank() },
            meta.albumTitle?.toString()?.takeIf { it.isNotBlank() },
        ).joinToString(" · ").takeIf { it.isNotBlank() }
    }
}

/**
 * Builds the API 1–7 fallback [PaneTemplate] for Car playback (and direct unit tests).
 *
 * Enforces `Pane.Builder`'s <=2 action cap and `ActionStrip`'s <=1 titled action cap.
 */
@Suppress("DEPRECATION")
internal fun buildLegacyPlaybackPane(controller: Player?): PaneTemplate {
    val meta = controller?.currentMediaItem?.mediaMetadata
    val pane = Pane.Builder()
    val row =
        Row
            .Builder()
            .setTitle(meta?.title?.toString()?.takeIf { it.isNotBlank() } ?: "Nothing playing")
    meta
        ?.artist
        ?.toString()
        ?.takeIf { it.isNotBlank() }
        ?.let { row.addText(it) }
    meta
        ?.albumTitle
        ?.toString()
        ?.takeIf { it.isNotBlank() }
        ?.let { row.addText(it) }
    pane.addRow(row.build())
    var actionStrip: ActionStrip? = null
    if (controller != null) {
        val hasPrev = controller.hasPreviousMediaItem()
        val hasNext = controller.hasNextMediaItem()
        if (hasPrev && !hasNext) {
            pane.addAction(
                Action
                    .Builder()
                    .setTitle("Prev")
                    .setOnClickListener { controller.seekToPrevious() }
                    .build(),
            )
        }
        pane.addAction(
            Action
                .Builder()
                .setTitle(if (controller.isPlaying) "Pause" else "Play")
                .setOnClickListener { togglePlayerPlayback(controller) }
                .build(),
        )
        if (hasNext) {
            pane.addAction(
                Action
                    .Builder()
                    .setTitle("Next")
                    .setOnClickListener { controller.seekToNext() }
                    .build(),
            )
        }
        if (hasPrev && hasNext) {
            actionStrip =
                ActionStrip
                    .Builder()
                    .addAction(
                        Action
                            .Builder()
                            .setTitle("Prev")
                            .setOnClickListener { controller.seekToPrevious() }
                            .build(),
                    ).build()
        }
    }
    val builder =
        PaneTemplate
            .Builder(pane.build())
            .setTitle("Now playing")
            .setHeaderAction(Action.BACK)
    actionStrip?.let { builder.setActionStrip(it) }
    return builder.build()
}

/**
 * Rich cover-art [PaneTemplate] used on API 1–7 playback and the root Now Playing tab.
 */
@Suppress("DEPRECATION")
internal fun buildCarPlaybackPane(
    carContext: CarContext,
    controller: Player?,
    openFullPlayer: (() -> Unit)? = null,
    forTab: Boolean = false,
): PaneTemplate {
    val current = controller?.currentMediaItem
    val meta = current?.mediaMetadata
    val pane = Pane.Builder()
    runCatching {
        pane.setImage(MusicCarArtwork.carIconFor(carContext, current))
    }

    val title = meta?.title?.toString()?.takeIf { it.isNotBlank() } ?: "Nothing playing"
    val artistAlbum =
        listOfNotNull(
            meta?.artist?.toString()?.takeIf { it.isNotBlank() },
            meta?.albumTitle?.toString()?.takeIf { it.isNotBlank() },
        ).joinToString(" · ").takeIf { it.isNotBlank() }

    val primaryRow = Row.Builder().setTitle(title)
    artistAlbum?.let { primaryRow.addText(it) }
    if (controller != null) {
        primaryRow.addText(MusicCarBrowseItems.playbackStatusSummary(controller))
    }
    pane.addRow(primaryRow.build())

    if (controller != null && controller.hasNextMediaItem()) {
        val nextIndex = controller.nextMediaItemIndex
        val nextMeta = runCatching { controller.getMediaItemAt(nextIndex).mediaMetadata }.getOrNull()
        val nextTitle = nextMeta?.title?.toString()?.takeIf { it.isNotBlank() }
        if (nextTitle != null) {
            val nextRow = Row.Builder().setTitle("Up next · $nextTitle")
            nextMeta.artist
                ?.toString()
                ?.takeIf { it.isNotBlank() }
                ?.let { nextRow.addText(it) }
            pane.addRow(nextRow.build())
        }
    }

    var actionStrip: ActionStrip? = null
    if (controller != null) {
        val playIconRes = if (controller.isPlaying) R.drawable.ic_car_pause else R.drawable.ic_car_play
        pane.addAction(
            Action
                .Builder()
                .setTitle(if (controller.isPlaying) "Pause" else "Play")
                .setIcon(MusicCarBrowseItems.drawableIcon(carContext, playIconRes))
                .setBackgroundColor(CarColor.PRIMARY)
                .setOnClickListener { togglePlayerPlayback(controller) }
                .build(),
        )
        when {
            controller.hasNextMediaItem() ->
                pane.addAction(
                    Action
                        .Builder()
                        .setTitle("Next")
                        .setIcon(MusicCarBrowseItems.drawableIcon(carContext, R.drawable.ic_car_next))
                        .setOnClickListener { controller.seekToNext() }
                        .build(),
                )
            controller.hasPreviousMediaItem() ->
                pane.addAction(
                    Action
                        .Builder()
                        .setTitle("Prev")
                        .setIcon(MusicCarBrowseItems.drawableIcon(carContext, R.drawable.ic_car_prev))
                        .setOnClickListener { controller.seekToPrevious() }
                        .build(),
                )
            openFullPlayer != null ->
                pane.addAction(
                    Action
                        .Builder()
                        .setTitle("Player")
                        .setIcon(MusicCarBrowseItems.drawableIcon(carContext, R.drawable.ic_car_now_playing))
                        .setOnClickListener { openFullPlayer() }
                        .build(),
                )
        }
        // PaneTemplate.setActionStrip enforces <= 2 actions total.
        val stripBuilder = ActionStrip.Builder()
        if (controller.hasPreviousMediaItem() && controller.hasNextMediaItem()) {
            stripBuilder.addAction(
                Action
                    .Builder()
                    .setIcon(MusicCarBrowseItems.drawableIcon(carContext, R.drawable.ic_car_prev))
                    .setOnClickListener { controller.seekToPrevious() }
                    .build(),
            )
            stripBuilder.addAction(MusicCarBrowseItems.shuffleIconAction(carContext, controller))
        } else {
            stripBuilder.addAction(MusicCarBrowseItems.shuffleIconAction(carContext, controller))
            stripBuilder.addAction(MusicCarBrowseItems.repeatIconAction(carContext, controller))
        }
        actionStrip = stripBuilder.build()
    }

    val builder = PaneTemplate.Builder(pane.build())
    if (!forTab) {
        builder.setTitle("Now playing")
        builder.setHeaderAction(Action.BACK)
    }
    actionStrip?.let { builder.setActionStrip(it) }
    return builder.build()
}
