package com.vayunmathur.music.service.car

import androidx.annotation.OptIn
import androidx.car.app.CarContext
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Header
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.Player
import com.vayunmathur.library.log.Log
import com.vayunmathur.music.platform.togglePlayerPlayback

/**
 * Now playing: title/artist/album rows plus transport actions.
 *
 * Transport goes through the shared `MediaController` (same session the
 * phone UI drives), so car and phone stay in lockstep. Actions are
 * title-only: music ships no playback drawables (launcher icons are
 * generated), and title actions need none. Refreshes on player events via
 * [invalidate].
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

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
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
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                state.unobserve(onStateChanged)
                attachedPlayer?.removeListener(listener)
                attachedPlayer = null
            }
        })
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
        // API 8+: the dedicated media playback template. The host renders
        // transport from the registered MediaSession token (see
        // MusicCarSession token note); our Pane content below is the API 1–7
        // fallback so old hosts still show now-playing + actions.
        if (carContext.getCarAppApiLevel() >= MIN_API_MEDIA_TEMPLATE) {
            val builder = androidx.car.app.media.model.MediaPlaybackTemplate.Builder()
                .setHeader(
                    Header.Builder()
                        .setStartHeaderAction(Action.BACK)
                        .setTitle(nowPlayingTitle())
                        .build()
                )
            if (carContext.getCarAppApiLevel() >= MIN_API_MEDIA_STYLE) {
                runCatching {
                    builder.setStyle(
                        androidx.car.app.media.model.MediaPlaybackStyle.Builder()
                            .build()
                    )
                }.onFailure { Log.status("MusicCarPlaybackScreen", "MediaPlaybackStyle unavailable", it) }
            }
            return builder.build()
        }
        return legacyPaneTemplate()
    }

    private fun nowPlayingTitle(): String {
        val meta = state.controller?.currentMediaItem?.mediaMetadata
        return meta?.title?.toString() ?: "Now playing"
    }

    @Suppress("DEPRECATION")
    private fun legacyPaneTemplate(): Template = buildLegacyPlaybackPane(state.controller)
}

/**
 * Builds the API 1–7 fallback [PaneTemplate] for Car playback.
 *
 * `Pane.Builder` enforces at most 2 actions; placing Play/Pause in the pane
 * and Prev/Next in the [ActionStrip] prevents an `IllegalArgumentException`
 * whenever a middle track has both previous and next items.
 */
@Suppress("DEPRECATION")
internal fun buildLegacyPlaybackPane(controller: Player?): PaneTemplate {
    val meta = controller?.currentMediaItem?.mediaMetadata
    val pane = Pane.Builder()
    val row = Row.Builder()
        .setTitle(meta?.title?.toString() ?: "Nothing playing")
    meta?.artist?.let { row.addText(it.toString()) }
    meta?.albumTitle?.let { row.addText(it.toString()) }
    pane.addRow(row.build())
    var actionStrip: ActionStrip? = null
    if (controller != null) {
        // Car App Library enforces <=2 actions on Pane and <=1 custom-title action on ActionStrip.
        // Put Play/Pause + one skip action in Pane, and move Prev to the ActionStrip only when
        // both Prev and Next are available so middle tracks never throw IllegalArgumentException.
        val hasPrev = controller.hasPreviousMediaItem()
        val hasNext = controller.hasNextMediaItem()
        if (hasPrev && !hasNext) {
            pane.addAction(
                Action.Builder()
                    .setTitle("Prev")
                    .setOnClickListener { controller.seekToPrevious() }
                    .build(),
            )
        }
        pane.addAction(
            Action.Builder()
                .setTitle(if (controller.isPlaying) "Pause" else "Play")
                .setOnClickListener { togglePlayerPlayback(controller) }
                .build(),
        )
        if (hasNext) {
            pane.addAction(
                Action.Builder()
                    .setTitle("Next")
                    .setOnClickListener { controller.seekToNext() }
                    .build(),
            )
        }
        if (hasPrev && hasNext) {
            actionStrip = ActionStrip.Builder()
                .addAction(
                    Action.Builder()
                        .setTitle("Prev")
                        .setOnClickListener { controller.seekToPrevious() }
                        .build(),
                )
                .build()
        }
    }
    val builder = PaneTemplate.Builder(pane.build())
        .setTitle("Now playing")
        .setHeaderAction(Action.BACK)
    actionStrip?.let { builder.setActionStrip(it) }
    return builder.build()
}
