package com.vayunmathur.musichoarder.data

import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.DownloadState
import com.vayunmathur.musichoarder.domain.FolderLayout
import com.vayunmathur.musichoarder.domain.MusicTrack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HoarderRepositoryTest {
    @Test
    fun repository_enqueuesAndSkipsDuplicates() =
        runTest {
            val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
            val repo = HoarderRepository.createForTest(ctx)
            val track1 =
                MusicTrack(
                    videoId = "trk00000001",
                    title = "One More Time",
                    artist = "Daft Punk",
                    album = "Discovery",
                    trackNumber = 1,
                )
            val track2 =
                MusicTrack(
                    videoId = "trk00000002",
                    title = "Aerodynamic",
                    artist = "Daft Punk",
                    album = "Discovery",
                    trackNumber = 2,
                )

            val first =
                repo.enqueueTracks(
                    tracks = listOf(track1, track2),
                    format = AudioFormat.M4A,
                    skipDuplicates = true,
                    nowMillis = FIXED_TIME_MS,
                )
            assertEquals(2, first.addedCount)
            assertEquals(0, first.skippedDuplicateCount)

            repo.markCompleted(
                videoId = track1.videoId,
                finalBytes = 4_000_000L,
                mediaStoreUri = "content://media/external/audio/media/42",
                relativePath = "Music/Daft Punk/Discovery/",
                fileName = "01 - One More Time.m4a",
                format = AudioFormat.M4A,
                completedAtMillis = FIXED_TIME_MS + 10_000L,
            )
            val second =
                repo.enqueueTracks(
                    tracks = listOf(track1, track2),
                    format = AudioFormat.M4A,
                    skipDuplicates = true,
                    nowMillis = FIXED_TIME_MS + 20_000L,
                )
            assertEquals(0, second.addedCount)
            assertEquals(2, second.skippedDuplicateCount)
        }

    @Test
    fun repository_editsTagsPausesResumesAndPersistsPrefs() =
        runTest {
            val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
            val repo = HoarderRepository.createForTest(ctx)
            val track =
                MusicTrack(
                    videoId = "trk00000003",
                    title = "Voyager",
                    artist = "Daft Punk",
                    album = "Discovery",
                    trackNumber = 10,
                )
            repo.enqueueTracks(listOf(track), AudioFormat.M4A, skipDuplicates = false, nowMillis = FIXED_TIME_MS)

            val edited =
                repo.applyTagEdits(
                    TrackTagEdits(
                        videoId = track.videoId,
                        title = "Voyager (Remastered)",
                        artist = "Daft Punk",
                        albumArtist = "Daft Punk",
                        album = "Discovery",
                        trackNumber = 10,
                        trackTotal = 14,
                        year = "2001",
                        genre = "French House",
                        lyrics = "Instrumental",
                    ),
                )
            assertNotNull(edited)
            assertEquals("Voyager (Remastered)", edited?.title)
            assertEquals("French House", edited?.genre)

            repo.pauseAll()
            assertEquals(DownloadState.PAUSED, repo.getTrack(track.videoId)?.downloadState)
            repo.resumeAll()
            assertEquals(DownloadState.QUEUED, repo.getTrack(track.videoId)?.downloadState)

            repo.prefs.setPreferredFormat(AudioFormat.OPUS)
            repo.prefs.setMaxConcurrency(6)
            repo.prefs.setFolderLayout(FolderLayout.ALBUM_ONLY)
            val settings = repo.prefs.settings.first()
            assertEquals(AudioFormat.OPUS, settings.preferredFormat)
            assertEquals(6, settings.maxConcurrency)
            assertEquals(FolderLayout.ALBUM_ONLY, settings.folderLayout)
        }

    private companion object {
        const val FIXED_TIME_MS = 1_767_225_600_000L
    }
}
