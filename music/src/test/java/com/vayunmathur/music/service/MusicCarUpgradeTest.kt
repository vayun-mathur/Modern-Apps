package com.vayunmathur.music.service

import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.annotation.OptIn
import androidx.car.app.CarContext
import androidx.car.app.model.TabTemplate
import androidx.car.app.testing.TestCarContext
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.music.service.car.MusicCarBrowseScreen
import com.vayunmathur.music.service.car.MusicCarState
import com.vayunmathur.music.service.car.buildCarPlaybackPane
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicCarUpgradeTest {
    @Before
    fun setUp() {
        FakeAndroidKeyStore.install()
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun carContext(apiLevel: Int): TestCarContext {
        val carContext = TestCarContext.createCarContext(context)
        val field = CarContext::class.java.getDeclaredField("mCarAppApiLevel")
        field.isAccessible = true
        field.setInt(carContext, apiLevel)
        return carContext
    }

    @OptIn(UnstableApi::class)
    @Test
    fun rootAndTabsEmitStandardAndroidAutoMediaConstantsExtras() {
        val tree = MusicLibraryTree(context)
        try {
            val rootExtras = tree.rootItem().mediaMetadata.extras
            assertNotNull(rootExtras)
            assertEquals(
                MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                rootExtras.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE),
            )
            assertEquals(
                MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                rootExtras.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE),
            )

            val tabsById = tree.children(MusicLibraryTree.ROOT).associateBy { it.mediaId }
            for (gridTab in listOf(
                MusicLibraryTree.TAB_PLAYLISTS,
                MusicLibraryTree.TAB_ALBUMS,
                MusicLibraryTree.TAB_ARTISTS,
            )) {
                val extras = tabsById[gridTab]?.mediaMetadata?.extras
                assertNotNull(extras, gridTab)
                assertEquals(
                    MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                    extras.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE),
                    gridTab,
                )
            }
            assertEquals(
                MusicLibraryTree.GROUP_ALL_SONGS,
                tabsById[MusicLibraryTree.TAB_SONGS]
                    ?.mediaMetadata
                    ?.extras
                    ?.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE),
            )
            assertEquals(
                MusicLibraryTree.GROUP_RECENTLY_PLAYED,
                tabsById[MusicLibraryTree.TAB_RECENT]
                    ?.mediaMetadata
                    ?.extras
                    ?.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE),
            )
        } finally {
            tree.release()
        }
    }

    @Test
    fun favoriteToggleTracksStateInMemory() {
        val tree = MusicLibraryTree(context)
        try {
            assertFalse(tree.isFavorite("42"))
            assertTrue(tree.toggleFavorite("42"))
            assertTrue(tree.isFavorite("42"))
            assertFalse(tree.toggleFavorite("42"))
            assertFalse(tree.isFavorite("42"))
            assertFalse(tree.toggleFavorite("not-a-number"))
        } finally {
            tree.release()
        }
    }

    @OptIn(UnstableApi::class)
    @Test
    fun playbackServiceExposesShuffleRepeatAndFavoriteCustomActions() {
        val controller = Robolectric.buildService(PlaybackService::class.java)
        val service = controller.create().get()
        try {
            val info =
                MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                    context.packageName,
                    1,
                    1,
                    1,
                    1,
                    true,
                    Bundle.EMPTY,
                    true,
                )
            val session = service.onGetSession(info)
            assertNotNull(session)
            val implField = MediaSession::class.java.getDeclaredField("impl").apply { isAccessible = true }
            val impl = implField.get(session)
            val onConnect =
                impl.javaClass
                    .getMethod(
                        "onConnectOnHandler",
                        MediaSession.ControllerInfo::class.java,
                    ).apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val result =
                (
                    onConnect.invoke(impl, info)
                        as com.google.common.util.concurrent.ListenableFuture<MediaSession.ConnectionResult>
                ).get()
            assertTrue(
                result.availableSessionCommands.contains(SessionCommand(PlaybackService.ACTION_SHUFFLE, Bundle.EMPTY)),
            )
            assertTrue(
                result.availableSessionCommands.contains(SessionCommand(PlaybackService.ACTION_REPEAT, Bundle.EMPTY)),
            )
            assertTrue(
                result.availableSessionCommands.contains(SessionCommand(PlaybackService.ACTION_FAVORITE, Bundle.EMPTY)),
            )
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun browseRootBuildsFourTabTemplateWithIconsOnApi6Plus() {
        val tree = MusicLibraryTree(context)
        try {
            val state = MusicCarState(tree)
            val template = MusicCarBrowseScreen(carContext(8), MusicLibraryTree.ROOT, state).onGetTemplate()
            assertTrue(template is TabTemplate, "expected TabTemplate, got $template")
            val tabTitles = template.tabs.map { it.title.toString() }
            assertEquals(listOf("Library", "Playlists", "Albums", "Now Playing"), tabTitles)
            assertTrue(template.tabs.all { it.icon != null })
        } finally {
            tree.release()
        }
    }

    @Test
    fun carPlaybackPaneIncludesCoverArtMetadataUpNextAndControls() {
        val player =
            object : SimpleBasePlayer(Looper.getMainLooper()) {
                override fun getState(): State {
                    val track1 =
                        MediaItem
                            .Builder()
                            .setMediaId("1")
                            .setMediaMetadata(
                                MediaMetadata
                                    .Builder()
                                    .setTitle("Midnight Drive")
                                    .setArtist("Neon Wave")
                                    .setAlbumTitle("OutRun")
                                    .build(),
                            ).build()
                    val track2 =
                        MediaItem
                            .Builder()
                            .setMediaId("2")
                            .setMediaMetadata(
                                MediaMetadata
                                    .Builder()
                                    .setTitle("Pacific Coast")
                                    .setArtist("Neon Wave")
                                    .build(),
                            ).build()
                    val items =
                        listOf(track1, track2).mapIndexed { index, item ->
                            MediaItemData
                                .Builder(index)
                                .setMediaItem(item)
                                .setDurationUs(180_000_000L)
                                .build()
                        }
                    return State
                        .Builder()
                        .setAvailableCommands(
                            Player.Commands
                                .Builder()
                                .addAllCommands()
                                .build(),
                        ).setPlayWhenReady(true, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                        .setPlaybackState(STATE_READY)
                        .setShuffleModeEnabled(true)
                        .setRepeatMode(Player.REPEAT_MODE_ALL)
                        .setPlaylist(items)
                        .setCurrentMediaItemIndex(0)
                        .build()
                }
            }
        val pane = buildCarPlaybackPane(carContext(7), player)
        assertNotNull(pane.pane.image)
        assertEquals(2, pane.pane.rows.size)
        assertEquals(
            "Midnight Drive",
            pane.pane.rows[0]
                .title
                ?.toString(),
        )
        assertTrue(
            pane.pane.rows[0]
                .texts
                .any { it.toString().contains("Shuffle On") },
        )
        assertTrue(
            pane.pane.rows[1]
                .title
                ?.toString()
                ?.contains("Pacific Coast") == true,
        )
        assertEquals(2, pane.pane.actions.size)
        assertEquals(2, pane.actionStrip?.actions?.size)
    }
}
