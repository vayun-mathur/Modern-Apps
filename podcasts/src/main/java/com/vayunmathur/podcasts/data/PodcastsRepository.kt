package com.vayunmathur.podcasts.data

import android.content.Context
import com.vayunmathur.library.room.RoomRepository
import com.vayunmathur.podcasts.domain.ChapterMark
import com.vayunmathur.podcasts.domain.ChaptersParser
import com.vayunmathur.podcasts.domain.OpmlFeed
import com.vayunmathur.podcasts.domain.OpmlParser
import com.vayunmathur.podcasts.domain.ParsedEpisode
import com.vayunmathur.podcasts.domain.ParsedPodcastFeed
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.domain.RssPodcastParser
import com.vayunmathur.podcasts.domain.ServerCatalogParser
import com.vayunmathur.podcasts.network.Networking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Single owner of the encrypted [PodcastsDatabase], first-party catalog sync
 * (`https://static.maproj.org/podcasts/v1/`), optional private RSS/OPML feeds,
 * and offline episode downloads. Queue, audiobooks, and bookmarks live on [library].
 */
class PodcastsRepository private constructor(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : RoomRepository<PodcastsDatabase>(context, PodcastsDatabase::class, DB_NAME) {
    private val prefs = PodcastsPrefs(appContext)
    private val downloadStore = EpisodeDownloadStore(appContext, ioDispatcher)

    /** Queue, local audiobooks, and bookmark store sharing this encrypted database. */
    val library: PodcastsLibraryStore = PodcastsLibraryStore({ db.libraryDao() }, ioDispatcher)

    val allShows: Flow<List<PodcastShow>> get() = db.showDao().observeAllShows()
    val subscribedShows: Flow<List<PodcastShow>> get() = db.showDao().observeSubscribedShows()
    val subscribedEpisodes: Flow<List<PodcastEpisode>> get() = db.showDao().observeSubscribedEpisodes()
    val downloads: Flow<List<PodcastEpisode>> get() = db.showDao().observeDownloads()

    fun observeEpisodesForShow(showId: String): Flow<List<PodcastEpisode>> = db.showDao().observeEpisodesForShow(showId)

    suspend fun showById(showId: String): PodcastShow? = db.showDao().showById(showId)

    suspend fun episodeById(episodeId: String): PodcastEpisode? = db.showDao().episodeById(episodeId)

    /**
     * Syncs the first-party catalog (`https://static.maproj.org/podcasts/v1/catalog.json`)
     * with conditional-GET validators, then refreshes subscribed shows.
     */
    suspend fun syncCatalogAndSubscriptions(nowMillis: Long = System.currentTimeMillis()): Boolean =
        withContext(ioDispatcher) {
            val catalogOk = syncServerCatalog()
            val subscribed = db.showDao().subscribedShows()
            var anyShowOk = false
            for (show in subscribed) {
                if (refreshShow(show.id, nowMillis)) anyShowOk = true
            }
            catalogOk || anyShowOk
        }

    /** Pulls `https://static.maproj.org/podcasts/v1/catalog.json` and merges shows into Room. */
    suspend fun syncServerCatalog(): Boolean =
        withContext(ioDispatcher) {
            val dao = db.showDao()
            val existing = dao.allShows().associateBy { it.id }
            val meta = if (existing.isEmpty()) CatalogCacheMeta() else prefs.readCatalogCacheMeta()
            when (
                val fetched = Networking.fetchCatalogConditional(meta.etag, meta.lastModified)
            ) {
                is Networking.CatalogFetchResult.NotModified -> true
                Networking.CatalogFetchResult.Unavailable -> false
                is Networking.CatalogFetchResult.Modified ->
                    mergeServerCatalog(fetched, meta, existing, dao)
            }
        }

    /** Refreshes one show's episodes from `static.maproj.org/podcasts/v1/feeds/{id}.json` or private RSS. */
    suspend fun refreshShow(
        showId: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean =
        withContext(ioDispatcher) {
            val dao = db.showDao()
            val show = dao.showById(showId) ?: return@withContext false
            val catalogId = show.catalogId
            if (catalogId != null) {
                val jsonText = Networking.fetchServerFeedJson(catalogId) ?: return@withContext false
                val snapshot =
                    ServerCatalogParser.parseFeedSnapshot(jsonText, Networking::feedJsonUrl)
                        ?: return@withContext false
                dao.upsertShow(show.copy(lastRefreshedMillis = nowMillis))
                mergeParsedEpisodes(show.id, snapshot.episodes)
                true
            } else {
                refreshPrivateRssShow(show, nowMillis)
            }
        }

    /** Subscribes to a private RSS/Atom feed URL explicitly entered by the user. */
    suspend fun subscribePrivateRss(
        feedUrl: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): PodcastShow? =
        withContext(ioDispatcher) {
            val trimmed = feedUrl.trim()
            if (!PlaybackDomain.isHttpUrl(trimmed)) return@withContext null
            val xml =
                try {
                    Networking.fetchPrivateRss(trimmed)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    return@withContext null
                }
            val parsed = RssPodcastParser.parse(xml) ?: return@withContext null
            savePrivateParsedFeed(trimmed, parsed, nowMillis)
        }

    /** Toggles subscription state for [showId], refreshing episodes immediately when subscribing. */
    suspend fun setSubscribed(
        showId: String,
        subscribed: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ) = withContext(ioDispatcher) {
        db.showDao().setSubscribed(showId, subscribed, if (subscribed) nowMillis else 0L)
        if (subscribed) refreshShow(showId, nowMillis)
    }

    /**
     * Persists a show selected from the 853k offline search index into Room (preserving any
     * existing subscription/speed state unless [subscribe] overrides it) and fetches its
     * first-party episode snapshot (`static.maproj.org/podcasts/v1/feeds/{id}.json`) if available.
     */
    suspend fun ensureOfflineShow(
        show: PodcastShow,
        subscribe: Boolean? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): PodcastShow =
        withContext(ioDispatcher) {
            val dao = db.showDao()
            val prev = dao.showById(show.id)
            val effectiveSubscribed = subscribe ?: prev?.subscribed ?: false
            val effectiveSubscribedAt =
                when {
                    subscribe == true -> prev?.subscribedAtMillis?.takeIf { it > 0L } ?: nowMillis
                    subscribe == false -> 0L
                    else -> prev?.subscribedAtMillis ?: 0L
                }
            val merged =
                show.copy(
                    subscribed = effectiveSubscribed,
                    subscribedAtMillis = effectiveSubscribedAt,
                    lastRefreshedMillis = prev?.lastRefreshedMillis ?: 0L,
                    playbackSpeed = prev?.playbackSpeed ?: PlaybackDomain.DEFAULT_SPEED,
                )
            dao.upsertShow(merged)
            if (subscribe != false) {
                refreshShow(merged.id, nowMillis)
            }
            merged
        }

    /** Imports an OPML XML string and subscribes to every valid feed URL inside it. Returns count added. */
    suspend fun importOpml(
        xml: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Int =
        withContext(ioDispatcher) {
            val feeds = OpmlParser.parse(xml)
            val dao = db.showDao()
            var imported = 0
            for (feed in feeds) {
                val showId = PlaybackDomain.stableId("rss", feed.xmlUrl)
                val existing = dao.showById(showId)
                if (existing == null) {
                    dao.upsertShow(
                        PodcastShow(
                            id = showId,
                            title = feed.title,
                            feedUrl = feed.xmlUrl,
                            categories = feed.category.orEmpty(),
                            subscribed = true,
                            subscribedAtMillis = nowMillis,
                        ),
                    )
                    imported++
                } else if (!existing.subscribed) {
                    dao.setSubscribed(showId, true, nowMillis)
                    imported++
                }
            }
            imported
        }

    /** Exports all subscribed shows as an OPML 2.0 XML document. */
    suspend fun exportOpml(): String =
        withContext(ioDispatcher) {
            val feeds =
                db.showDao().subscribedShows().map { show ->
                    OpmlFeed(title = show.title, xmlUrl = show.feedUrl, category = show.categories.ifBlank { null })
                }
            OpmlParser.export(feeds)
        }

    /** Downloads [episodeId] to app storage and fetches external JSON chapters if referenced. */
    suspend fun downloadEpisode(episodeId: String): Boolean =
        withContext(ioDispatcher) {
            val dao = db.showDao()
            val episode = dao.episodeById(episodeId) ?: return@withContext false
            fetchExternalChaptersIfNeeded(episode)
            downloadStore.download(episode, dao)
        }

    /** Deletes the local audio download for [episodeId]. */
    suspend fun deleteDownload(episodeId: String) =
        withContext(ioDispatcher) {
            val dao = db.showDao()
            val episode = dao.episodeById(episodeId) ?: return@withContext
            downloadStore.deleteDownload(episode, dao)
        }

    /** Deletes every downloaded episode audio file from app storage. */
    suspend fun deleteAllDownloads() =
        withContext(ioDispatcher) {
            val dao = db.showDao()
            val downloaded = dao.observeDownloads().first()
            for (ep in downloaded) downloadStore.deleteDownload(ep, dao)
        }

    /** Persists resume position and completion state, auto-deleting played downloads when enabled. */
    suspend fun saveProgress(
        mediaId: String,
        isAudiobook: Boolean,
        positionMs: Long,
        durationMs: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ) = withContext(ioDispatcher) {
        val completed = PlaybackDomain.isCompleted(positionMs, durationMs)
        val normalizedPos = PlaybackDomain.normalizeResumePosition(positionMs, durationMs)
        if (isAudiobook) {
            db.libraryDao().updateAudiobookProgress(mediaId, normalizedPos, completed, nowMillis)
        } else {
            val dao = db.showDao()
            dao.updateEpisodeProgress(mediaId, normalizedPos, completed)
            if (completed && prefs.autoDeletePlayed.first()) {
                dao.episodeById(mediaId)?.takeIf { it.downloadStatus == DownloadStatus.DOWNLOADED }?.let { ep ->
                    downloadStore.deleteDownload(ep, dao)
                }
            }
        }
    }

    /** Marks an episode played/unplayed explicitly from UI. */
    suspend fun setEpisodePlayed(
        episodeId: String,
        played: Boolean,
    ) = withContext(ioDispatcher) {
        val dao = db.showDao()
        val ep = dao.episodeById(episodeId) ?: return@withContext
        dao.updateEpisodeProgress(episodeId, if (played) 0L else ep.positionMs, played)
        if (played && ep.downloadStatus == DownloadStatus.DOWNLOADED && prefs.autoDeletePlayed.first()) {
            downloadStore.deleteDownload(ep, dao)
        }
    }

    /** Updates playback speed for an audiobook or a podcast show. */
    suspend fun saveSpeedForItem(
        mediaId: String,
        isAudiobook: Boolean,
        speed: Float,
    ) = withContext(ioDispatcher) {
        val clamped = PlaybackDomain.clampSpeed(speed)
        if (isAudiobook) {
            db.libraryDao().setAudiobookSpeed(mediaId, clamped)
        } else {
            db.showDao().episodeById(mediaId)?.let { ep -> db.showDao().setShowSpeed(ep.showId, clamped) }
        }
    }

    /** Fetches and persists Podcasting 2.0 JSON chapters for [episode] if not yet loaded. */
    suspend fun fetchExternalChaptersIfNeeded(episode: PodcastEpisode): List<ChapterMark> =
        withContext(ioDispatcher) {
            val existing = ChaptersParser.decodeChapters(episode.chaptersJson)
            if (existing.isNotEmpty() || episode.chaptersUrl.isNullOrBlank()) return@withContext existing
            val raw = Networking.fetchChaptersJson(episode.chaptersUrl) ?: return@withContext emptyList()
            val parsed = ChaptersParser.parseJsonChapters(raw)
            if (parsed.isNotEmpty()) {
                db.showDao().updateEpisodeChapters(episode.id, ChaptersParser.encodeChapters(parsed))
            }
            parsed
        }

    /** Seeds a show + episodes directly (used by tests and offline fixtures). */
    suspend fun upsertShowAndEpisodes(
        show: PodcastShow,
        episodes: List<PodcastEpisode>,
    ) = withContext(ioDispatcher) {
        db.showDao().upsertShow(show)
        if (episodes.isNotEmpty()) db.showDao().upsertEpisodes(episodes)
    }

    private suspend fun mergeServerCatalog(
        fetched: Networking.CatalogFetchResult.Modified,
        meta: CatalogCacheMeta,
        existing: Map<String, PodcastShow>,
        dao: PodcastsShowDao,
    ): Boolean {
        val stamp = ServerCatalogParser.generatedAtStamp(fetched.json)
        if (stamp != null && stamp == meta.generatedAt && existing.isNotEmpty()) return true
        val parsed = ServerCatalogParser.parseCatalog(fetched.json, Networking::feedJsonUrl) ?: return false
        val merged =
            parsed.shows.map { cat ->
                val prev = existing[cat.id]
                PodcastShow(
                    id = cat.id,
                    title = cat.title,
                    author = cat.author,
                    description = cat.description,
                    feedUrl = cat.feedJsonUrl,
                    catalogId = cat.id,
                    artworkUrl = cat.artworkUrl,
                    categories = cat.categories.joinToString(", "),
                    language = cat.language,
                    subscribed = prev?.subscribed ?: false,
                    subscribedAtMillis = prev?.subscribedAtMillis ?: 0L,
                    lastRefreshedMillis = prev?.lastRefreshedMillis ?: 0L,
                    playbackSpeed = prev?.playbackSpeed ?: PlaybackDomain.DEFAULT_SPEED,
                )
            }
        if (merged.isNotEmpty()) dao.upsertShows(merged)
        prefs.setCatalogCacheMeta(CatalogCacheMeta(parsed.generatedAt, fetched.etag, fetched.lastModified))
        return true
    }

    private suspend fun refreshPrivateRssShow(
        show: PodcastShow,
        nowMillis: Long,
    ): Boolean {
        val xml =
            try {
                Networking.fetchPrivateRss(show.feedUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                return false
            }
        val parsed = RssPodcastParser.parse(xml) ?: return false
        db.showDao().upsertShow(
            show.copy(
                title = parsed.title.ifBlank { show.title },
                author = parsed.author.ifBlank { show.author },
                description = parsed.description.ifBlank { show.description },
                artworkUrl = parsed.artworkUrl ?: show.artworkUrl,
                language = parsed.language ?: show.language,
                categories = parsed.categories.joinToString(", ").ifBlank { show.categories },
                lastRefreshedMillis = nowMillis,
            ),
        )
        mergeParsedEpisodes(show.id, parsed.episodes)
        return true
    }

    private suspend fun savePrivateParsedFeed(
        feedUrl: String,
        parsed: ParsedPodcastFeed,
        nowMillis: Long,
    ): PodcastShow {
        val showId = PlaybackDomain.stableId("rss", feedUrl)
        val existing = db.showDao().showById(showId)
        val show =
            PodcastShow(
                id = showId,
                title = parsed.title,
                author = parsed.author,
                description = parsed.description,
                feedUrl = feedUrl,
                catalogId = null,
                artworkUrl = parsed.artworkUrl,
                categories = parsed.categories.joinToString(", "),
                language = parsed.language,
                subscribed = true,
                subscribedAtMillis = existing?.subscribedAtMillis?.takeIf { it > 0L } ?: nowMillis,
                lastRefreshedMillis = nowMillis,
                playbackSpeed = existing?.playbackSpeed ?: PlaybackDomain.DEFAULT_SPEED,
            )
        db.showDao().upsertShow(show)
        mergeParsedEpisodes(showId, parsed.episodes)
        return show
    }

    private suspend fun mergeParsedEpisodes(
        showId: String,
        parsed: List<ParsedEpisode>,
    ) {
        if (parsed.isEmpty()) return
        val dao = db.showDao()
        val existing = dao.episodesForShow(showId).associateBy { it.id }
        val rows =
            parsed.map { ep ->
                val id = PlaybackDomain.stableId("ep", "$showId|${ep.guid}")
                val prev = existing[id]
                val chaptersJson =
                    if (ep.chapters.isNotEmpty()) {
                        ChaptersParser.encodeChapters(ep.chapters)
                    } else {
                        prev?.chaptersJson
                            ?: "[]"
                    }
                PodcastEpisode(
                    id = id,
                    showId = showId,
                    title = ep.title,
                    description = ep.description,
                    audioUrl = ep.audioUrl,
                    audioMimeType = ep.audioMimeType,
                    artworkUrl = ep.artworkUrl,
                    publishedAtMillis = ep.publishedAtMillis,
                    durationMs = if (ep.durationMs > 0L) ep.durationMs else prev?.durationMs ?: 0L,
                    episodeNumber = ep.episodeNumber,
                    seasonNumber = ep.seasonNumber,
                    chaptersUrl = ep.chaptersUrl ?: prev?.chaptersUrl,
                    chaptersJson = chaptersJson,
                    positionMs = prev?.positionMs ?: 0L,
                    played = prev?.played ?: false,
                    downloadStatus = prev?.downloadStatus ?: DownloadStatus.NONE,
                    downloadProgress = prev?.downloadProgress ?: 0,
                    localFilePath = prev?.localFilePath,
                    fileSizeBytes = prev?.fileSizeBytes?.takeIf { it > 0L } ?: ep.fileSizeBytes,
                )
            }
        dao.upsertEpisodes(rows)
    }

    /** Process-wide singleton accessor for [PodcastsRepository]. */
    companion object {
        @Volatile
        private var instance: PodcastsRepository? = null

        fun get(context: Context): PodcastsRepository =
            instance ?: synchronized(this) {
                instance ?: PodcastsRepository(context.applicationContext).also { instance = it }
            }
    }
}
