package com.vayunmathur.podcasts.data

import android.content.Context
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.network.Networking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Manages episode audio files stored under app-private `files/podcast_downloads/`.
 */
class EpisodeDownloadStore(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val downloadsDir: File = File(context.applicationContext.filesDir, DOWNLOADS_SUBDIR)

    /** Resolves a safe deterministic file path inside `files/podcast_downloads/` for [episode]. */
    fun targetFileFor(episode: PodcastEpisode): File {
        val ext = extensionForMime(episode.audioMimeType, episode.audioUrl)
        val safeName = PlaybackDomain.stableId("ep", episode.id).replace(':', '_')
        return File(downloadsDir, "$safeName.$ext")
    }

    /** Downloads [episode] via [Networking], updating Room progress and final local path. */
    suspend fun download(
        episode: PodcastEpisode,
        dao: PodcastsShowDao,
    ): Boolean {
        val target = targetFileFor(episode)
        dao.updateEpisodeDownload(
            episodeId = episode.id,
            status = DownloadStatus.DOWNLOADING,
            progress = 0,
            localPath = null,
            fileSize = episode.fileSizeBytes,
        )
        return try {
            val bytes =
                Networking.downloadAudioToFile(
                    url = episode.audioUrl,
                    destFile = target,
                    onProgress = { pct ->
                        dao.updateEpisodeDownload(
                            episodeId = episode.id,
                            status = DownloadStatus.DOWNLOADING,
                            progress = pct,
                            localPath = null,
                            fileSize = episode.fileSizeBytes,
                        )
                    },
                    ioDispatcher = ioDispatcher,
                )
            dao.updateEpisodeDownload(
                episodeId = episode.id,
                status = DownloadStatus.DOWNLOADED,
                progress = FULL_PROGRESS,
                localPath = target.absolutePath,
                fileSize = if (bytes > 0L) bytes else episode.fileSizeBytes,
            )
            true
        } catch (e: CancellationException) {
            dao.updateEpisodeDownload(episode.id, DownloadStatus.NONE, 0, null, episode.fileSizeBytes)
            throw e
        } catch (_: IOException) {
            dao.updateEpisodeDownload(episode.id, DownloadStatus.FAILED, 0, null, episode.fileSizeBytes)
            false
        }
    }

    /** Deletes the downloaded file for [episode] and resets its Room download state. */
    suspend fun deleteDownload(
        episode: PodcastEpisode,
        dao: PodcastsShowDao,
    ) {
        val path = episode.localFilePath
        if (!path.isNullOrBlank()) {
            withContext(ioDispatcher) {
                val file = File(path)
                val canonicalRoot = downloadsDir.canonicalFile
                val canonicalFile = file.canonicalFile
                if (canonicalFile.path.startsWith(canonicalRoot.path)) {
                    canonicalFile.delete()
                }
            }
        }
        dao.updateEpisodeDownload(episode.id, DownloadStatus.NONE, 0, null, episode.fileSizeBytes)
    }

    private fun extensionForMime(
        mime: String,
        url: String,
    ): String {
        val lowerMime = mime.lowercase(Locale.US)
        return when {
            lowerMime.contains("mp4") || lowerMime.contains("m4a") || lowerMime.contains("aac") -> "m4a"
            lowerMime.contains("ogg") -> "ogg"
            lowerMime.contains("opus") -> "opus"
            lowerMime.contains("flac") -> "flac"
            else -> {
                val fromUrl = url.substringBefore('?').substringAfterLast('.', "").lowercase(Locale.US)
                if (fromUrl in ALLOWED_EXTENSIONS) fromUrl else "mp3"
            }
        }
    }

    private companion object {
        const val DOWNLOADS_SUBDIR = "podcast_downloads"
        const val FULL_PROGRESS = 100
        val ALLOWED_EXTENSIONS = setOf("mp3", "m4a", "m4b", "ogg", "opus", "flac", "aac")
    }
}
