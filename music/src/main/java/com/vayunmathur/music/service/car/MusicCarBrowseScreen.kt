package com.vayunmathur.music.service.car

import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.model.Action
import androidx.car.app.model.GridSection
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.RowSection
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import com.vayunmathur.library.log.Log
import com.vayunmathur.music.R
import com.vayunmathur.music.service.MusicLibraryTree

/**
 * Car App Library browse screen for `:music`.
 *
 * Root on API 6+ renders a 4-tab [TabTemplate] (`Library`, `Playlists`, `Albums`,
 * `Now Playing`) with cover-art [GridTemplate] / [GridSection] tiles, crisp song
 * rows with thumbnails, and an inline Now Playing pane. Deeper levels use
 * [SectionedItemTemplate] (API 8+) with Shuffle/Play-all chips or [ListTemplate]
 * (API 1–7).
 */
class MusicCarBrowseScreen(
    carContext: CarContext,
    private val nodeId: String,
    private val state: MusicCarState,
) : Screen(carContext) {
    internal companion object {
        const val TAG = "MusicCarBrowseScreen"
        const val TAB_NOW_PLAYING = "tab_now_playing"
        const val MIN_API_TABS = 6
        const val MIN_API_SECTIONED = 8
        const val MIN_API_CHIPS = 9
        private const val RECENT_PREVIEW_LIMIT = 5
    }

    private var selectedTabId: String = MusicLibraryTree.TAB_SONGS
    private val onStateChanged: () -> Unit = { invalidate() }

    init {
        state.observe(onStateChanged)
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    state.unobserve(onStateChanged)
                }
            },
        )
    }

    override fun onGetTemplate(): Template {
        if (nodeId == MusicLibraryTree.ROOT && carContext.getCarAppApiLevel() >= MIN_API_TABS) {
            runCatching { return tabTemplate() }
                .onFailure { Log.status(TAG, "TabTemplate unavailable; falling back", it) }
        }
        if (carContext.getCarAppApiLevel() >= MIN_API_SECTIONED) {
            runCatching { return sectionedTemplate() }
                .onFailure { Log.status(TAG, "SectionedItemTemplate unavailable; falling back", it) }
        }
        return legacyListTemplate()
    }

    @Suppress("DEPRECATION")
    private fun tabTemplate(): Template {
        val tabs =
            listOf(
                TabSpec(MusicLibraryTree.TAB_SONGS, "Library", R.drawable.ic_car_library),
                TabSpec(MusicLibraryTree.TAB_PLAYLISTS, "Playlists", R.drawable.ic_car_playlists),
                TabSpec(MusicLibraryTree.TAB_ALBUMS, "Albums", R.drawable.ic_car_albums),
                TabSpec(TAB_NOW_PLAYING, "Now Playing", R.drawable.ic_car_now_playing),
            )
        val builder =
            TabTemplate.Builder(
                object : TabTemplate.TabCallback {
                    override fun onTabSelected(tabContentId: String) {
                        selectedTabId = tabContentId
                        invalidate()
                    }
                },
            )
        for (spec in tabs) {
            builder.addTab(
                Tab
                    .Builder()
                    .setTitle(spec.title)
                    .setContentId(spec.id)
                    .setIcon(MusicCarBrowseItems.drawableIcon(carContext, spec.iconRes))
                    .build(),
            )
        }
        return builder
            .setTabContents(TabContents.Builder(tabContentFor(selectedTabId)).build())
            .setActiveTabContentId(selectedTabId)
            .setHeaderAction(Action.APP_ICON)
            .build()
    }

    private fun tabContentFor(tabId: String): Template =
        when (tabId) {
            TAB_NOW_PLAYING ->
                buildCarPlaybackPane(
                    carContext = carContext,
                    controller = state.controller,
                    openFullPlayer = { screenManager.push(MusicCarPlaybackScreen(carContext, state)) },
                    forTab = true,
                )
            MusicLibraryTree.TAB_ALBUMS,
            MusicLibraryTree.TAB_PLAYLISTS,
            -> gridOrEmptyContent(tabId)
            else -> libraryTabContent()
        }

    @Suppress("DEPRECATION")
    private fun gridOrEmptyContent(tabId: String): Template {
        val tiles = MusicCarBrowseItems.coverTiles(carContext, state.tree, state.tree.children(tabId), ::openNode)
        if (tiles.isEmpty()) {
            val label = if (tabId == MusicLibraryTree.TAB_ALBUMS) "Albums" else "Playlists"
            return listContent(tabId, label)
        }
        val list = ItemList.Builder().apply { tiles.forEach { addItem(it) } }.build()
        return GridTemplate
            .Builder()
            .setSingleList(list)
            .setItemSize(GridTemplate.ITEM_SIZE_LARGE)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun libraryTabContent(): Template {
        if (carContext.getCarAppApiLevel() >= MIN_API_SECTIONED) {
            val songs = state.tree.children(MusicLibraryTree.TAB_SONGS)
            val recent = state.tree.children(MusicLibraryTree.TAB_RECENT)
            val builder = SectionedItemTemplate.Builder()
            if (carContext.getCarAppApiLevel() >= MIN_API_CHIPS && songs.isNotEmpty()) {
                runCatching { builder.addSection(quickActionChips(songs)) }
                    .onFailure { Log.status(TAG, "ChipSection unavailable; skipping", it) }
            }
            if (recent.isNotEmpty()) {
                builder.addSection(
                    RowSection
                        .Builder()
                        .setTitle(MusicLibraryTree.GROUP_RECENTLY_PLAYED)
                        .setItems(songRows(recent.take(RECENT_PREVIEW_LIMIT)))
                        .build(),
                )
            }
            builder.addSection(
                RowSection
                    .Builder()
                    .setTitle(MusicLibraryTree.GROUP_ALL_SONGS)
                    .setItems(songRows(songs))
                    .build(),
            )
            return builder.build()
        }
        return listContent(MusicLibraryTree.TAB_SONGS, "Library")
    }

    @Suppress("DEPRECATION")
    private fun sectionedTemplate(): Template {
        val tree = state.tree
        val title =
            tree
                .item(nodeId)
                ?.mediaMetadata
                ?.title
                ?.toString() ?: "Music"
        val items = tree.children(nodeId)
        val builder = SectionedItemTemplate.Builder()
        if (carContext.getCarAppApiLevel() >= MIN_API_CHIPS && items.isNotEmpty()) {
            runCatching { builder.addSection(quickActionChips(items)) }
                .onFailure { Log.status(TAG, "ChipSection unavailable; skipping quick actions", it) }
        }
        return builder
            .addSection(contentSection(nodeId, title, items))
            .setHeader(
                Header
                    .Builder()
                    .setStartHeaderAction(Action.BACK)
                    .setTitle(title)
                    .build(),
            ).apply { MusicCarBrowseItems.playAllAction(carContext, items, ::playAll)?.let { addAction(it) } }
            .build()
    }

    @OptIn(ExperimentalCarApi::class)
    @Suppress("DEPRECATION")
    private fun quickActionChips(items: List<MediaItem>): androidx.car.app.model.ChipSection {
        val section =
            androidx.car.app.model.ChipSection
                .Builder()
        section.addItem(
            androidx.car.app.model.Chip
                .Builder()
                .setTitle("Shuffle all")
                .setOnClickListener { shuffleAll(items.map { it.mediaId }) }
                .build(),
        )
        if (items.any { it.mediaMetadata.isPlayable == true && it.mediaMetadata.isBrowsable != true }) {
            section.addItem(
                androidx.car.app.model.Chip
                    .Builder()
                    .setTitle("Play all")
                    .setOnClickListener { playAll(items.map { it.mediaId }) }
                    .build(),
            )
        }
        return section.build()
    }

    @Suppress("DEPRECATION")
    private fun contentSection(
        id: String,
        title: String,
        items: List<MediaItem>,
    ): androidx.car.app.model.Section<*> {
        val isGridNode = id == MusicLibraryTree.TAB_ALBUMS || id == MusicLibraryTree.TAB_PLAYLISTS
        return if (isGridNode && items.any { it.mediaMetadata.isBrowsable == true }) {
            GridSection
                .Builder()
                .setTitle(title)
                .setItems(MusicCarBrowseItems.coverTiles(carContext, state.tree, items, ::openNode))
                .build()
        } else {
            RowSection
                .Builder()
                .setTitle(title)
                .setItems(songRows(items))
                .build()
        }
    }

    private fun songRows(items: List<MediaItem>): List<Row> =
        items.mapNotNull { MusicCarBrowseItems.songRow(carContext, state.tree, it, ::openNode, ::play) }

    @Suppress("DEPRECATION")
    private fun listContent(
        tabId: String,
        label: String,
    ): Template {
        val items = state.tree.children(tabId)
        val list = ItemList.Builder()
        if (items.isEmpty()) {
            list.addItem(Row.Builder().setTitle(carContext.getString(R.string.car_empty)).build())
        } else {
            songRows(items).forEach { list.addItem(it) }
        }
        return ListTemplate
            .Builder()
            .setSingleList(list.build())
            .setTitle(label)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun legacyListTemplate(): Template {
        val tree = state.tree
        val title =
            tree
                .item(nodeId)
                ?.mediaMetadata
                ?.title
                ?.toString() ?: "Music"
        val items = tree.children(nodeId)
        val list = ItemList.Builder()
        if (nodeId != MusicLibraryTree.ROOT && items.isEmpty()) {
            list.addItem(Row.Builder().setTitle(carContext.getString(R.string.car_empty)).build())
        }
        songRows(items).forEach { list.addItem(it) }
        val builder =
            ListTemplate
                .Builder()
                .setSingleList(list.build())
                .setTitle(title)
                .setHeaderAction(if (nodeId == MusicLibraryTree.ROOT) Action.APP_ICON else Action.BACK)
        MusicCarBrowseItems.playAllAction(carContext, items, ::playAll)?.let { builder.addAction(it) }
        return builder.build()
    }

    private fun openNode(targetId: String) {
        screenManager.push(MusicCarBrowseScreen(carContext, targetId, state))
    }

    private fun play(mediaId: String) {
        val playable = state.tree.resolveForPlayback(mediaId) ?: return
        val controller = state.controller ?: return
        controller.setMediaItem(playable)
        controller.prepare()
        controller.play()
        state.tree.markPlayed(listOf(mediaId))
        screenManager.push(MusicCarPlaybackScreen(carContext, state))
    }

    private fun playAll(mediaIds: List<String>) {
        val playables = mediaIds.mapNotNull { state.tree.resolveForPlayback(it) }
        if (playables.isEmpty()) return
        val controller = state.controller ?: return
        controller.setMediaItems(playables)
        controller.prepare()
        controller.play()
        state.tree.markPlayed(listOf(playables.first().mediaId))
        screenManager.push(MusicCarPlaybackScreen(carContext, state))
    }

    private fun shuffleAll(mediaIds: List<String>) {
        val playables = mediaIds.mapNotNull { state.tree.resolveForPlayback(it) }.shuffled()
        if (playables.isEmpty()) return
        val controller = state.controller ?: return
        controller.setMediaItems(playables)
        controller.prepare()
        controller.play()
        state.tree.markPlayed(listOf(playables.first().mediaId))
        screenManager.push(MusicCarPlaybackScreen(carContext, state))
    }

    private data class TabSpec(
        val id: String,
        val title: String,
        @param:DrawableRes val iconRes: Int,
    )
}
