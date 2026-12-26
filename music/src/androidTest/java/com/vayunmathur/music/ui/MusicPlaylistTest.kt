package com.vayunmathur.music.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST
import com.vayunmathur.music.platform.PlaybackManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full playlist CRUD and membership E2E coverage:
 * - Create Playlist dialog: blank-disabled guard, Cancel, Confirm.
 * - Rename Playlist dialog: Cancel, Confirm.
 * - Delete Playlist dialog: Cancel, Confirm.
 * - Add to Playlist dialog: Cancel, inline New Playlist creation, multi-select Confirm.
 * - Playlist detail: Play, Shuffle, and remove track with UI + Room verification.
 */
@RunWith(AndroidJUnit4::class)
class MusicPlaylistTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val seededUris = mutableListOf<Uri>()

    @Before
    fun setup() {
        MusicE2eHarness.grantAllRequestedPermissions(instrumentation)
        MusicE2eHarness.cleanupTracks(targetContext, seededUris)
        cleanupTestPlaylists()
    }

    @After
    fun tearDown() {
        MusicE2eHarness.pausePlaybackIfPlaying(instrumentation)
        MusicE2eHarness.cleanupTracks(targetContext, seededUris)
        cleanupTestPlaylists()
    }

    private fun cleanupTestPlaylists() {
        MusicE2eHarness.deletePlaylistsByName(
            targetContext,
            CANCELLED_PLAYLIST,
            CREATED_PLAYLIST,
            ORIGINAL_PLAYLIST,
            CANCELLED_RENAME,
            RENAMED_PLAYLIST,
            TARGET_PLAYLIST,
            INLINE_PLAYLIST,
        )
    }

    @Test
    fun createPlaylistDialog_cancelAndConfirm_updatesUiAndRepository() {
        MusicE2eHarness.launchGranted(instrumentation, device)

        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.PLAYLISTS_TAB)), TIMEOUT)) {
            "Playlists tab missing"
        }.click()

        // Open Create dialog -> blank Create button is disabled -> Cancel discards input.
        requireNotNull(device.wait(Until.findObject(By.descContains(MusicE2eHarness.NEW_PLAYLIST_DESC)), TIMEOUT)) {
            "New Playlist FAB missing"
        }.click()
        assertNotNull(
            "Create Playlist dialog never opened",
            device.wait(Until.findObject(By.text(MusicE2eHarness.CREATE_DIALOG_TITLE)), TIMEOUT),
        )
        val createBtnDisabled = device.wait(Until.findObject(By.text(MusicE2eHarness.CREATE_BUTTON)), TIMEOUT)
        assertNotNull("Create button missing", createBtnDisabled)
        assertFalse(
            "Create button must be disabled when name is blank",
            createBtnDisabled!!.parent?.isEnabled ?: createBtnDisabled.isEnabled,
        )

        requireNotNull(device.wait(Until.findObject(By.clazz(MusicE2eHarness.EDIT_TEXT_CLASS)), TIMEOUT)) {
            "Create Playlist name field missing"
        }.text = CANCELLED_PLAYLIST
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.CANCEL_BUTTON)), TIMEOUT)) {
            "Create Playlist Cancel button missing"
        }.click()
        assertTrue(
            "Create Playlist dialog stayed open after Cancel",
            device.wait(Until.gone(By.text(MusicE2eHarness.CREATE_DIALOG_TITLE)), TIMEOUT),
        )
        runBlocking {
            assertTrue(
                "Cancelled playlist must not be stored",
                MusicRepository.get(targetContext).getAllPlaylists().none { it.name == CANCELLED_PLAYLIST },
            )
        }

        // Open Create dialog again -> Confirm persists playlist in UI and Room.
        requireNotNull(device.wait(Until.findObject(By.descContains(MusicE2eHarness.NEW_PLAYLIST_DESC)), TIMEOUT)) {
            "New Playlist FAB missing for confirm step"
        }.click()
        assertNotNull(
            "Create Playlist dialog never reopened",
            device.wait(Until.findObject(By.text(MusicE2eHarness.CREATE_DIALOG_TITLE)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.clazz(MusicE2eHarness.EDIT_TEXT_CLASS)), TIMEOUT)) {
            "Create Playlist name field missing"
        }.text = CREATED_PLAYLIST
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.CREATE_BUTTON)), TIMEOUT)) {
            "Create button missing"
        }.click()
        assertNotNull(
            "new playlist never appeared in the Playlists tab",
            device.wait(Until.findObject(By.text(CREATED_PLAYLIST)), TIMEOUT),
        )
        assertTrue(
            "new playlist never persisted in repository",
            MusicE2eHarness.pollUntil {
                runBlocking {
                    MusicRepository.get(targetContext).getAllPlaylists().any { it.name == CREATED_PLAYLIST }
                }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun renameAndDeleteDialogs_cancelAndConfirm_updateUiAndRepository() {
        val playlistId =
            runBlocking {
                MusicRepository.get(targetContext).upsertPlaylist(Playlist(name = ORIGINAL_PLAYLIST))
            }
        assertTrue("seeded playlist id must be positive", playlistId > 0)

        MusicE2eHarness.launchGranted(instrumentation, device)

        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.PLAYLISTS_TAB)), TIMEOUT)) {
            "Playlists tab missing"
        }.click()
        requireNotNull(device.wait(Until.findObject(By.text(ORIGINAL_PLAYLIST)), TIMEOUT)) {
            "seeded playlist missing from Playlists tab"
        }.click()
        assertNotNull(
            "PlaylistDetail never opened",
            device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_PLAYLIST)), TIMEOUT),
        )

        // Rename Cancel: title and repository remain unchanged.
        requireNotNull(device.wait(Until.findObject(By.text(ORIGINAL_PLAYLIST)), TIMEOUT)) {
            "playlist detail title missing"
        }.click()
        assertNotNull(
            "Rename Playlist dialog never opened",
            device.wait(Until.findObject(By.text(MusicE2eHarness.RENAME_DIALOG_TITLE)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.clazz(MusicE2eHarness.EDIT_TEXT_CLASS)), TIMEOUT)) {
            "Rename field missing"
        }.text = CANCELLED_RENAME
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.CANCEL_BUTTON)), TIMEOUT)) {
            "Rename Cancel button missing"
        }.click()
        assertTrue(
            "Rename dialog stayed open after Cancel",
            device.wait(Until.gone(By.text(MusicE2eHarness.RENAME_DIALOG_TITLE)), TIMEOUT),
        )
        assertNotNull(
            "original playlist title disappeared after Rename Cancel",
            device.wait(Until.findObject(By.text(ORIGINAL_PLAYLIST)), TIMEOUT),
        )
        runBlocking {
            assertTrue(
                "repository should still hold original name after Cancel",
                MusicRepository
                    .get(targetContext)
                    .getAllPlaylists()
                    .any { it.id == playlistId && it.name == ORIGINAL_PLAYLIST },
            )
        }

        // Rename Confirm: UI and repository reflect the new name.
        requireNotNull(device.wait(Until.findObject(By.text(ORIGINAL_PLAYLIST)), TIMEOUT)) {
            "playlist detail title missing for Rename Confirm"
        }.click()
        requireNotNull(device.wait(Until.findObject(By.clazz(MusicE2eHarness.EDIT_TEXT_CLASS)), TIMEOUT)) {
            "Rename field missing"
        }.text = RENAMED_PLAYLIST
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.RENAME_BUTTON)), TIMEOUT)) {
            "Rename confirm button missing"
        }.click()
        assertNotNull(
            "renamed playlist title never appeared",
            device.wait(Until.findObject(By.text(RENAMED_PLAYLIST)), TIMEOUT),
        )
        assertTrue(
            "repository never persisted renamed playlist",
            MusicE2eHarness.pollUntil {
                runBlocking {
                    MusicRepository
                        .get(targetContext)
                        .getAllPlaylists()
                        .any { it.id == playlistId && it.name == RENAMED_PLAYLIST }
                }
            },
        )

        // Delete Cancel: dialog dismisses, detail stays visible, repository keeps playlist.
        requireNotNull(device.wait(Until.findObject(By.descContains(MusicE2eHarness.DELETE_PLAYLIST_DESC)), TIMEOUT)) {
            "Delete Playlist icon missing"
        }.click()
        assertNotNull(
            "Delete Playlist dialog never opened",
            device.wait(Until.findObject(By.text(MusicE2eHarness.DELETE_DIALOG_TITLE)), TIMEOUT),
        )
        assertNotNull(
            "Delete confirmation prompt missing playlist name",
            device.wait(Until.findObject(By.text("Delete \"$RENAMED_PLAYLIST\"?")), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.CANCEL_BUTTON)), TIMEOUT)) {
            "Delete Cancel button missing"
        }.click()
        assertTrue(
            "Delete dialog stayed open after Cancel",
            device.wait(Until.gone(By.text(MusicE2eHarness.DELETE_DIALOG_TITLE)), TIMEOUT),
        )
        assertNotNull(
            "PlaylistDetail left screen after Delete Cancel",
            device.wait(Until.findObject(By.text(RENAMED_PLAYLIST)), TIMEOUT),
        )

        // Delete Confirm: removes from repository and returns to Playlists tab.
        requireNotNull(device.wait(Until.findObject(By.descContains(MusicE2eHarness.DELETE_PLAYLIST_DESC)), TIMEOUT)) {
            "Delete Playlist icon missing for confirm"
        }.click()
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.DELETE_BUTTON)), TIMEOUT)) {
            "Delete confirm button missing"
        }.click()
        assertTrue(
            "repository still holds deleted playlist",
            MusicE2eHarness.pollUntil {
                runBlocking {
                    MusicRepository.get(targetContext).getAllPlaylists().none { it.id == playlistId }
                }
            },
        )
        assertNotNull(
            "Playlists tab did not return after deleting playlist",
            device.wait(Until.findObject(By.text(MusicE2eHarness.PLAYLISTS_TAB)), TIMEOUT),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun addAndRemoveTracks_throughDialogsAndDetail_updatesUiAndRepository() {
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = TRACK_FOR_PLAYLIST,
                artist = "AAA Playlist Artist",
                album = "AAA Playlist Album",
                trackNumber = 1,
                subdir = "Playlist",
            )
        val targetPlaylistId =
            runBlocking {
                MusicRepository.get(targetContext).upsertPlaylist(Playlist(name = TARGET_PLAYLIST))
            }
        MusicE2eHarness.awaitLibraryTracks(targetContext, TRACK_FOR_PLAYLIST)
        val trackId =
            runBlocking {
                MusicRepository
                    .get(targetContext)
                    .getAllMusic()
                    .first { it.title == TRACK_FOR_PLAYLIST }
                    .id
            }

        MusicE2eHarness.launchGranted(instrumentation, device)
        val playback = PlaybackManager.getInstance(targetContext)

        assertNotNull(
            "seeded track missing from Home tab",
            device.wait(Until.findObject(By.text(TRACK_FOR_PLAYLIST)), TIMEOUT),
        )
        // Filter to the exact seeded track so the single visible Add-to-Playlist button targets it.
        requireNotNull(device.wait(Until.findObject(By.clazz(MusicE2eHarness.EDIT_TEXT_CLASS)), TIMEOUT)) {
            "Home search field missing"
        }.text = TRACK_FOR_PLAYLIST
        assertNotNull(
            "filtered track missing from Home tab",
            device.wait(Until.findObject(By.text(TRACK_FOR_PLAYLIST)), TIMEOUT),
        )

        // AddToPlaylistDialog Cancel: select a playlist, tap Cancel, verify no membership saved.
        val addButtons =
            device.wait(
                Until.findObjects(By.descContains(MusicE2eHarness.ADD_TO_PLAYLIST_DESC)),
                TIMEOUT,
            )
        assertNotNull("Add to Playlist button missing on track row", addButtons)
        addButtons!!.first().click()
        assertNotNull(
            "Add to Playlist dialog never opened",
            device.wait(Until.findObject(By.text(MusicE2eHarness.ADD_TO_PLAYLIST_TITLE)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.text(TARGET_PLAYLIST)), TIMEOUT)) {
            "target playlist missing inside Add to Playlist dialog"
        }.click()
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.CANCEL_BUTTON)), TIMEOUT)) {
            "Cancel button missing in Add to Playlist dialog"
        }.click()
        assertTrue(
            "Add to Playlist dialog stayed open after Cancel",
            device.wait(Until.gone(By.text(MusicE2eHarness.ADD_TO_PLAYLIST_TITLE)), TIMEOUT),
        )
        runBlocking {
            assertTrue(
                "track must not be added when Add to Playlist dialog is cancelled",
                MusicRepository
                    .get(targetContext)
                    .getFromRight(targetPlaylistId, TYPE_MUSIC_PLAYLIST)
                    .isEmpty(),
            )
        }

        // AddToPlaylistDialog Confirm + inline New Playlist creation.
        val addButtonsAgain =
            device.wait(
                Until.findObjects(By.descContains(MusicE2eHarness.ADD_TO_PLAYLIST_DESC)),
                TIMEOUT,
            )
        assertNotNull("Add to Playlist button missing on retry", addButtonsAgain)
        addButtonsAgain!!.first().click()
        assertNotNull(
            "Add to Playlist dialog never reopened",
            device.wait(Until.findObject(By.text(MusicE2eHarness.ADD_TO_PLAYLIST_TITLE)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.clazz(MusicE2eHarness.EDIT_TEXT_CLASS)), TIMEOUT)) {
            "inline New Playlist field missing in Add to Playlist dialog"
        }.text = INLINE_PLAYLIST
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.ADD_DESC)), TIMEOUT)) {
            "inline Add icon missing in Add to Playlist dialog"
        }.click()
        val inlineOption = device.wait(Until.findObject(By.text(INLINE_PLAYLIST)), TIMEOUT)
        assertNotNull("inline-created playlist never appeared in dialog options", inlineOption)
        inlineOption!!.click()
        requireNotNull(device.wait(Until.findObject(By.text(TARGET_PLAYLIST)), TIMEOUT)) {
            "target playlist missing in dialog"
        }.click()
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.OK_BUTTON)), TIMEOUT)) {
            "OK button missing in Add to Playlist dialog"
        }.click()

        assertTrue(
            "track never persisted into target and inline playlists",
            MusicE2eHarness.pollUntil {
                runBlocking {
                    val repo = MusicRepository.get(targetContext)
                    val inlineId =
                        repo.getAllPlaylists().firstOrNull { it.name == INLINE_PLAYLIST }?.id
                            ?: return@runBlocking false
                    repo.getFromRight(targetPlaylistId, TYPE_MUSIC_PLAYLIST).contains(trackId) &&
                        repo.getFromRight(inlineId, TYPE_MUSIC_PLAYLIST).contains(trackId)
                }
            },
        )

        // Open PlaylistDetailScreen -> verify track count, Play, Shuffle, then Remove Track.
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.PLAYLISTS_TAB)), TIMEOUT)) {
            "Playlists tab missing"
        }.click()
        requireNotNull(device.wait(Until.findObject(By.text(TARGET_PLAYLIST)), TIMEOUT)) {
            "target playlist missing in Playlists tab"
        }.click()
        assertNotNull(
            "PlaylistDetail track missing",
            device.wait(Until.findObject(By.text(TRACK_FOR_PLAYLIST)), TIMEOUT),
        )
        assertNotNull(
            "PlaylistDetail song count '1 song' missing",
            device.wait(Until.findObject(By.text("1 song")), TIMEOUT),
        )

        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_PLAY)), TIMEOUT)) {
            "PlaylistDetail Play button missing"
        }.click()
        assertTrue(
            "PlaylistDetail Play never started playback under playlist source",
            MusicE2eHarness.pollUntil {
                playback.isPlaying.value && playback.currentSource.value == "playlist_$targetPlaylistId"
            },
        )
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_SHUFFLE)), TIMEOUT)) {
            "PlaylistDetail Shuffle button missing"
        }.click()
        assertTrue(
            "PlaylistDetail Shuffle never enabled shuffle mode",
            MusicE2eHarness.pollUntil { playback.shuffleMode.value },
        )

        val removeBtn =
            device.wait(
                Until.findObject(By.descContains(MusicE2eHarness.REMOVE_FROM_PLAYLIST_DESC)),
                TIMEOUT,
            )
        assertNotNull("Remove from playlist button missing on track row", removeBtn)
        removeBtn!!.click()

        assertNotNull(
            "PlaylistDetail song count never dropped to '0 songs'",
            device.wait(Until.findObject(By.text("0 songs")), TIMEOUT),
        )
        assertTrue(
            "track removal never persisted in repository",
            MusicE2eHarness.pollUntil {
                runBlocking {
                    MusicRepository
                        .get(targetContext)
                        .getFromRight(targetPlaylistId, TYPE_MUSIC_PLAYLIST)
                        .isEmpty()
                }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val TIMEOUT = MusicE2eHarness.CONTENT_TIMEOUT_MS
        private const val CANCELLED_PLAYLIST = "AAA Playlist Cancelled"
        private const val CREATED_PLAYLIST = "AAA Playlist Created"
        private const val ORIGINAL_PLAYLIST = "AAA Playlist Original"
        private const val CANCELLED_RENAME = "AAA Playlist Unsaved Rename"
        private const val RENAMED_PLAYLIST = "AAA Playlist Renamed"
        private const val TARGET_PLAYLIST = "AAA Playlist Target"
        private const val INLINE_PLAYLIST = "AAA Playlist Inline"
        private const val TRACK_FOR_PLAYLIST = "AAA Playlist Track 01"
    }
}
