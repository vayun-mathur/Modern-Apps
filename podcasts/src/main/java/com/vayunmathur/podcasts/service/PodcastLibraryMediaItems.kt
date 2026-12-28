package com.vayunmathur.podcasts.service

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import java.io.File

/**
 * Pure Media3 [MediaItem] builders and `MediaConstants` extras for [PodcastLibraryTree].
 */
internal object PodcastLibraryMediaItems {
    @OptIn(UnstableApi::class)
    fun rootItem(): MediaItem =
        browsableItem(
            mediaId = PodcastLibraryTree.ROOT,
            title = "Podcasts",
            mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
            browsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
        )

    @OptIn(UnstableApi::class)
    fun rootTabs(): List<MediaItem> =
        listOf(
            browsableItem(
                mediaId = PodcastLibraryTree.TAB_LATEST,
                title = PodcastLibraryTree.GROUP_LATEST,
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS,
                playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_LIST_ITEM,
                groupTitle = PodcastLibraryTree.GROUP_LATEST,
            ),
            browsableItem(
                mediaId = PodcastLibraryTree.TAB_SHOWS,
                title = PodcastLibraryTree.GROUP_SHOWS,
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS,
                browsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_GRID_ITEM,
                groupTitle = PodcastLibraryTree.GROUP_SHOWS,
            ),
            browsableItem(
                mediaId = PodcastLibraryTree.TAB_DOWNLOADS,
                title = PodcastLibraryTree.GROUP_DOWNLOADS,
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
                playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_LIST_ITEM,
                groupTitle = PodcastLibraryTree.GROUP_DOWNLOADS,
            ),
            browsableItem(
                mediaId = PodcastLibraryTree.TAB_AUDIOBOOKS,
                title = PodcastLibraryTree.GROUP_AUDIOBOOKS,
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS,
                playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_GRID_ITEM,
                groupTitle = PodcastLibraryTree.GROUP_AUDIOBOOKS,
            ),
            browsableItem(
                mediaId = PodcastLibraryTree.TAB_QUEUE,
                title = PodcastLibraryTree.GROUP_QUEUE,
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
                playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_LIST_ITEM,
                groupTitle = PodcastLibraryTree.GROUP_QUEUE,
            ),
        )

    @OptIn(UnstableApi::class)
    fun showNode(show: PodcastShow): MediaItem =
        browsableItem(
            mediaId = "${PodcastLibraryTree.PREFIX_SHOW}${show.id}",
            title = show.title,
            mediaType = MediaMetadata.MEDIA_TYPE_PODCAST,
            artist = show.author.takeIf { it.isNotBlank() },
            artworkUri = show.artworkUrl?.takeIf { it.isNotBlank() }?.toUri(),
            browsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
            singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            groupTitle = PodcastLibraryTree.GROUP_SHOWS,
        )

    @OptIn(UnstableApi::class)
    fun episodeItem(
        episode: PodcastEpisode,
        show: PodcastShow?,
        groupTitle: String?,
        includeMediaUri: Boolean,
    ): MediaItem {
        val artUri =
            episode.artworkUrl?.takeIf { it.isNotBlank() }?.toUri()
                ?: show?.artworkUrl?.takeIf { it.isNotBlank() }?.toUri()
        val downloadStatus = mapDownloadStatus(episode.downloadStatus)
        val metadata =
            MediaMetadata
                .Builder()
                .setTitle(episode.title)
                .setArtist(show?.title?.takeIf { it.isNotBlank() } ?: show?.author.orEmpty())
                .setAlbumTitle(show?.title.orEmpty())
                .setDescription(episode.description.takeIf { it.isNotBlank() })
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                .apply {
                    artUri?.let(::setArtworkUri)
                    if (episode.durationMs > 0L) setDurationMs(episode.durationMs)
                }.setExtras(
                    styleExtras(
                        playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                        groupTitle = groupTitle,
                        downloadStatus = downloadStatus,
                    ),
                ).build()

        val builder =
            MediaItem
                .Builder()
                .setMediaId("${PodcastLibraryTree.PREFIX_EPISODE}${episode.id}")
                .setMediaMetadata(metadata)
        if (includeMediaUri) {
            resolveEpisodeUri(episode)?.let(builder::setUri)
        }
        return builder.build()
    }

    @OptIn(UnstableApi::class)
    fun audiobookItem(
        book: Audiobook,
        groupTitle: String?,
        includeMediaUri: Boolean,
    ): MediaItem {
        val artUri =
            book.coverPath?.takeIf { it.isNotBlank() }?.let { path ->
                if (path.contains("://")) path.toUri() else Uri.fromFile(File(path))
            }
        val metadata =
            MediaMetadata
                .Builder()
                .setTitle(book.title)
                .setArtist(book.author.takeIf { it.isNotBlank() } ?: "Audiobook")
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                .apply {
                    artUri?.let(::setArtworkUri)
                    if (book.durationMs > 0L) setDurationMs(book.durationMs)
                }.setExtras(
                    styleExtras(
                        playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                        singleStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                        groupTitle = groupTitle,
                        downloadStatus = MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED,
                    ),
                ).build()

        val builder =
            MediaItem
                .Builder()
                .setMediaId("${PodcastLibraryTree.PREFIX_AUDIOBOOK}${book.id}")
                .setMediaMetadata(metadata)
        if (includeMediaUri && book.contentUri.isNotBlank()) {
            builder.setUri(book.contentUri.toUri())
        }
        return builder.build()
    }

    @OptIn(UnstableApi::class)
    private fun mapDownloadStatus(status: Int): Long =
        when (status) {
            DownloadStatus.DOWNLOADED -> MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED
            DownloadStatus.DOWNLOADING -> MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADING
            else -> MediaConstants.EXTRAS_VALUE_STATUS_NOT_DOWNLOADED
        }

    private fun resolveEpisodeUri(episode: PodcastEpisode): Uri? {
        val localPath = episode.localFilePath?.takeIf { it.isNotBlank() }
        if (episode.downloadStatus == DownloadStatus.DOWNLOADED && localPath != null) {
            val file = File(localPath)
            if (file.exists()) return Uri.fromFile(file)
        }
        return episode.audioUrl.takeIf { it.isNotBlank() }?.toUri()
    }

    private fun browsableItem(
        mediaId: String,
        title: String,
        mediaType: Int,
        artist: String? = null,
        artworkUri: Uri? = null,
        browsableStyle: Int? = null,
        playableStyle: Int? = null,
        singleStyle: Int? = null,
        groupTitle: String? = null,
    ): MediaItem {
        val meta =
            MediaMetadata
                .Builder()
                .setTitle(title)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(mediaType)
                .apply {
                    artist?.let(::setArtist)
                    artworkUri?.let(::setArtworkUri)
                }.setExtras(
                    styleExtras(
                        browsableStyle = browsableStyle,
                        playableStyle = playableStyle,
                        singleStyle = singleStyle,
                        groupTitle = groupTitle,
                    ),
                ).build()
        return MediaItem
            .Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(meta)
            .build()
    }

    @OptIn(UnstableApi::class)
    private fun styleExtras(
        browsableStyle: Int? = null,
        playableStyle: Int? = null,
        singleStyle: Int? = null,
        groupTitle: String? = null,
        downloadStatus: Long? = null,
    ): Bundle =
        Bundle().apply {
            browsableStyle?.let { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, it) }
            playableStyle?.let { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, it) }
            singleStyle?.let { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM, it) }
            groupTitle?.let { putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, it) }
            downloadStatus?.let { putLong(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS, it) }
        }
}
