package com.vayunmathur.music.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.platform.PlaybackManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Library browsing and search E2E coverage across all four tabs (Home/Songs,
 * Albums, Artists, Playlists) in both empty and seeded states, including
 * detail navigation (AlbumDetail <-> ArtistDetail), Play/Shuffle actions,
 * Shuffle-All FAB, and live search filter + clear across every tab.
 */
@RunWith(AndroidJUnit4::class)
class MusicLibraryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val seededUris = mutableListOf<Uri>()

    @Before
    fun setup() {
        MusicE2eHarness.grantAllRequestedPermissions(instrumentation)
        MusicE2eHarness.cleanupTracks(targetContext, seededUris)
        MusicE2eHarness.deletePlaylistsByName(targetContext, PLAYLIST_ALPHA, PLAYLIST_BETA)
    }

    @After
    fun tearDown() {
        MusicE2eHarness.pausePlaybackIfPlaying(instrumentation)
        MusicE2eHarness.cleanupTracks(targetContext, seededUris)
        MusicE2eHarness.deletePlaylistsByName(targetContext, PLAYLIST_ALPHA, PLAYLIST_BETA)
    }

    @Test
    fun launch_emptyLibraryTabs_showEmptyStates() {
        MusicE2eHarness.clearAllPlaylists(targetContext)
        val hasExternalAudio =
            runBlocking {
                val repo = MusicRepository.get(targetContext)
                repo.refresh()
                repo.getAllMusic().isNotEmpty()
            }

        MusicE2eHarness.launchGranted(instrumentation, device)

        // Playlists tab is backed by app-private Room, so empty state is always deterministic.
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.PLAYLISTS_TAB)), TIMEOUT)) {
            "Playlists tab missing"
        }.click()
        assertNotNull(
            "empty playlists title missing",
            device.wait(Until.findObject(By.text(MusicE2eHarness.EMPTY_PLAYLISTS_TITLE)), TIMEOUT),
        )
        assertNotNull(
            "empty playlists message missing",
            device.wait(Until.findObject(By.text(MusicE2eHarness.EMPTY_PLAYLISTS_MESSAGE)), TIMEOUT),
        )
        assertNotNull(
            "New Playlist FAB missing in empty playlists state",
            device.wait(Until.findObject(By.descContains(MusicE2eHarness.NEW_PLAYLIST_DESC)), TIMEOUT),
        )

        if (!hasExternalAudio) {
            requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.HOME_TAB)), TIMEOUT)) {
                "Home tab missing"
            }.click()
            assertNotNull(
                "empty songs title missing",
                device.wait(Until.findObject(By.text(MusicE2eHarness.EMPTY_SONGS_TITLE)), TIMEOUT),
            )
            assertNotNull(
                "empty songs message missing",
                device.wait(Until.findObject(By.text(MusicE2eHarness.EMPTY_SONGS_MESSAGE)), TIMEOUT),
            )

            requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.ALBUMS_TAB)), TIMEOUT)) {
                "Albums tab missing"
            }.click()
            assertNotNull(
                "empty albums title missing",
                device.wait(Until.findObject(By.text(MusicE2eHarness.EMPTY_ALBUMS_TITLE)), TIMEOUT),
            )
            assertNotNull(
                "empty albums message missing",
                device.wait(Until.findObject(By.text(MusicE2eHarness.EMPTY_ALBUMS_MESSAGE)), TIMEOUT),
            )

            requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.ARTISTS_TAB)), TIMEOUT)) {
                "Artists tab missing"
            }.click()
            assertNotNull(
                "empty artists title missing",
                device.wait(Until.findObject(By.text(MusicE2eHarness.EMPTY_ARTISTS_TITLE)), TIMEOUT),
            )
            assertNotNull(
                "empty artists message missing",
                device.wait(Until.findObject(By.text(MusicE2eHarness.EMPTY_ARTISTS_MESSAGE)), TIMEOUT),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun seededLibrary_tabsDetailsAndPlayShuffle_workEndToEnd() {
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = TRACK_ALPHA,
                artist = ARTIST_ALPHA,
                album = ALBUM_ALPHA,
                trackNumber = 1,
                subdir = "Library",
            )
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = TRACK_BETA,
                artist = ARTIST_BETA,
                album = ALBUM_BETA,
                trackNumber = 1,
                subdir = "Library",
            )
        MusicE2eHarness.awaitLibraryTracks(targetContext, TRACK_ALPHA, TRACK_BETA)

        MusicE2eHarness.launchGranted(instrumentation, device)
        val playback = PlaybackManager.getInstance(targetContext)

        // Home (Songs) tab: seeded rows and Shuffle-All FAB.
        assertNotNull(
            "first seeded track missing from Home tab",
            device.wait(Until.findObject(By.text(TRACK_ALPHA)), TIMEOUT),
        )
        assertNotNull(
            "second seeded track missing from Home tab",
            device.wait(Until.findObject(By.text(TRACK_BETA)), TIMEOUT),
        )
        val shuffleAllFab =
            device.wait(
                Until.findObject(By.descContains(MusicE2eHarness.SHUFFLE_ALL_DESC)),
                TIMEOUT,
            )
        assertNotNull("Shuffle-all FAB missing on Home tab", shuffleAllFab)
        shuffleAllFab!!.click()
        assertTrue(
            "Shuffle-all FAB never started shuffled playback",
            MusicE2eHarness.pollUntil {
                playback.isPlaying.value &&
                    playback.shuffleMode.value &&
                    playback.currentSource.value == "all_songs"
            },
        )

        // Albums tab -> AlbumDetailScreen -> Play, Shuffle, and Artist link.
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.ALBUMS_TAB)), TIMEOUT)) {
            "Albums tab missing"
        }.click()
        val albumRow = device.wait(Until.findObject(By.text(ALBUM_ALPHA)), TIMEOUT)
        assertNotNull("seeded album missing from Albums tab", albumRow)
        albumRow!!.click()

        assertNotNull(
            "AlbumDetail overline missing",
            device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_ALBUM)), TIMEOUT),
        )
        assertNotNull(
            "AlbumDetail track missing",
            device.wait(Until.findObject(By.text(TRACK_ALPHA)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_PLAY)), TIMEOUT)) {
            "AlbumDetail Play button missing"
        }.click()
        assertTrue(
            "AlbumDetail Play never switched playback source to album",
            MusicE2eHarness.pollUntil {
                playback.isPlaying.value &&
                    playback.currentSource.value?.startsWith("album_") == true &&
                    playback.currentSourceName.value == ALBUM_ALPHA
            },
        )
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_SHUFFLE)), TIMEOUT)) {
            "AlbumDetail Shuffle button missing"
        }.click()
        assertTrue(
            "AlbumDetail Shuffle never enabled shuffle mode",
            MusicE2eHarness.pollUntil { playback.shuffleMode.value },
        )

        // Tapping the artist link inside AlbumDetail opens ArtistDetailScreen.
        requireNotNull(device.wait(Until.findObject(By.text(ARTIST_ALPHA)), TIMEOUT)) {
            "Artist link missing in AlbumDetail"
        }.click()
        assertNotNull(
            "ArtistDetail overline missing after tapping artist link",
            device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_ARTIST)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.BACK_DESC)), TIMEOUT)) {
            "Back button missing on ArtistDetail"
        }.click()
        assertTrue(
            "ArtistDetail did not close after Back",
            device.wait(Until.gone(By.text(MusicE2eHarness.LABEL_ARTIST)), TIMEOUT),
        )
        assertNotNull(
            "AlbumDetail did not return after ArtistDetail Back",
            device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_ALBUM)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.BACK_DESC)), TIMEOUT)) {
            "Back button missing on AlbumDetail"
        }.click()
        assertTrue(
            "AlbumDetail did not close after Back",
            device.wait(Until.gone(By.text(MusicE2eHarness.LABEL_ALBUM)), TIMEOUT),
        )

        // Artists tab -> ArtistDetailScreen -> Play and Album link.
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.ARTISTS_TAB)), TIMEOUT)) {
            "Artists tab missing"
        }.click()
        assertTrue(
            "Albums tab did not transition away after tapping Artists tab",
            device.wait(Until.gone(By.text(ALBUM_ALPHA)), TIMEOUT),
        )
        val artistRow = device.wait(Until.findObject(By.text(ARTIST_BETA)), TIMEOUT)
        assertNotNull("seeded artist missing from Artists tab", artistRow)
        artistRow!!.click()

        assertNotNull(
            "ArtistDetail overline missing",
            device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_ARTIST)), TIMEOUT),
        )
        assertNotNull(
            "ArtistDetail Songs section missing",
            device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_SONGS)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_PLAY)), TIMEOUT)) {
            "ArtistDetail Play button missing"
        }.click()
        assertTrue(
            "ArtistDetail Play never switched playback source to artist",
            MusicE2eHarness.pollUntil {
                playback.isPlaying.value &&
                    playback.currentSource.value?.startsWith("artist_") == true &&
                    playback.currentSourceName.value == ARTIST_BETA
            },
        )
        requireNotNull(device.wait(Until.findObject(By.text(ALBUM_BETA)), TIMEOUT)) {
            "Album row missing inside ArtistDetail"
        }.click()
        assertNotNull(
            "AlbumDetail overline missing after tapping album on ArtistDetail",
            device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_ALBUM)), TIMEOUT),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun search_acrossAllFourTabs_filtersAndClears() {
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = TRACK_ALPHA,
                artist = ARTIST_ALPHA,
                album = ALBUM_ALPHA,
                trackNumber = 1,
                subdir = "Search",
            )
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = TRACK_BETA,
                artist = ARTIST_BETA,
                album = ALBUM_BETA,
                trackNumber = 1,
                subdir = "Search",
            )
        runBlocking {
            val repo = MusicRepository.get(targetContext)
            repo.upsertPlaylist(Playlist(name = PLAYLIST_ALPHA))
            repo.upsertPlaylist(Playlist(name = PLAYLIST_BETA))
        }
        MusicE2eHarness.awaitLibraryTracks(targetContext, TRACK_ALPHA, TRACK_BETA)

        MusicE2eHarness.launchGranted(instrumentation, device)

        // Home (Songs) search + clear.
        assertSearchFiltersAndClears(query = "LibTrack Alpha", expected = TRACK_ALPHA, hidden = TRACK_BETA)

        // Albums search + clear.
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.ALBUMS_TAB)), TIMEOUT)) {
            "Albums tab missing"
        }.click()
        assertSearchFiltersAndClears(query = "LibAlbum Beta", expected = ALBUM_BETA, hidden = ALBUM_ALPHA)

        // Artists search + clear.
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.ARTISTS_TAB)), TIMEOUT)) {
            "Artists tab missing"
        }.click()
        assertSearchFiltersAndClears(query = "LibArtist Alpha", expected = ARTIST_ALPHA, hidden = ARTIST_BETA)

        // Playlists search + clear.
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.PLAYLISTS_TAB)), TIMEOUT)) {
            "Playlists tab missing"
        }.click()
        assertSearchFiltersAndClears(query = "LibMix Beta", expected = PLAYLIST_BETA, hidden = PLAYLIST_ALPHA)

        assertEquals(packageName, device.currentPackageName)
    }

    private fun assertSearchFiltersAndClears(
        query: String,
        expected: String,
        hidden: String,
    ) {
        assertNotNull(
            "$expected must be visible before searching",
            device.wait(Until.findObject(By.text(expected)), TIMEOUT),
        )
        assertNotNull(
            "$hidden must be visible before searching",
            device.wait(Until.findObject(By.text(hidden)), TIMEOUT),
        )

        val field = device.wait(Until.findObject(By.clazz(MusicE2eHarness.EDIT_TEXT_CLASS)), TIMEOUT)
        assertNotNull("search EditText missing", field)
        field!!.click()
        val focusedField = device.wait(Until.findObject(By.clazz(MusicE2eHarness.EDIT_TEXT_CLASS)), TIMEOUT)
        assertNotNull("search EditText missing after focus", focusedField)
        focusedField!!.text = query

        assertTrue(
            "$hidden should be filtered out for query '$query'",
            device.wait(Until.gone(By.text(hidden)), TIMEOUT),
        )
        assertNotNull(
            "$expected must remain visible for query '$query'",
            device.wait(Until.findObject(By.text(expected)), TIMEOUT),
        )

        val clearButton = device.wait(Until.findObject(By.desc(MusicE2eHarness.CLOSE_DESC)), TIMEOUT)
        assertNotNull("search clear button missing", clearButton)
        clearButton!!.click()

        assertNotNull(
            "$hidden must reappear after clearing search",
            device.wait(Until.findObject(By.text(hidden)), TIMEOUT),
        )
    }

    private companion object {
        private const val TIMEOUT = MusicE2eHarness.CONTENT_TIMEOUT_MS
        private const val TRACK_ALPHA = "AAA LibTrack Alpha"
        private const val TRACK_BETA = "AAA LibTrack Beta"
        private const val ALBUM_ALPHA = "AAA LibAlbum Alpha"
        private const val ALBUM_BETA = "AAA LibAlbum Beta"
        private const val ARTIST_ALPHA = "AAA LibArtist Alpha"
        private const val ARTIST_BETA = "AAA LibArtist Beta"
        private const val PLAYLIST_ALPHA = "AAA LibMix Alpha"
        private const val PLAYLIST_BETA = "AAA LibMix Beta"
    }
}
