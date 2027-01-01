package com.vayunmathur.uniflix.data

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.RawResponse
import com.vayunmathur.library.network.StaticMirror
import com.vayunmathur.uniflix.domain.Episode
import com.vayunmathur.uniflix.domain.MediaDetail
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.domain.SeasonSummary
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * TMDB catalog client via R2 static copies and the self-hosted proxy. Keyless: the server holds
 * the TMDB API key.
 *
 * Catalog pages are the same for every user, so the server publishes them to R2
 * (location_share_server `src/handlers/tmdb.rs`): all 6 catalog lists (`trending/{movie,tv}`,
 * `top/{movie,tv}`, `discover/{movie,tv}`, pages 1..5) hourly, and per-title pages whenever
 * someone fetches them. List endpoints read strictly from [STATIC_BASE] with no proxy fallback
 * (page 1 at `[STATIC_BASE]<path>.json`, pages 2..5 at `[STATIC_BASE]<path>/page/<n>.json`).
 * Per-title pages read the static copy first and fall back to the proxy when missing or older
 * than [DETAIL_MAX_AGE_MS]; free-text search always uses the proxy.
 */
/** Length of the yyyy prefix of an ISO date. */
private const val YEAR_LENGTH = 4

/** Keyless TMDB catalog client; reads static catalog lists from R2 and per-title pages static-first. */
class TmdbApi {
    private val json = Json { ignoreUnknownKeys = true }

    private fun url(path: String): String = "$BASE$path"

    private fun staticListUrl(path: String, page: Int): String =
        if (page <= 1) "$STATIC_BASE$path.json" else "$STATIC_BASE$path/page/$page.json"

    /** Static copy of [path] when present and fresh, else the proxy's answer. */
    private suspend fun catalogGet(path: String, maxAgeMs: Long): RawResponse {
        val static = runCatching { uniflixGet("$STATIC_BASE$path.json") }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        if (static != null && StaticMirror.accept(static, maxAgeMs, System.currentTimeMillis())) return static
        return uniflixGet(url(path))
    }

    private fun decodePage(resp: RawResponse, requestedPage: Int): TmdbPage {
        if (!resp.isSuccess) error("HTTP ${resp.status}: TMDB request failed")
        val decoded = json.decodeFromString(TmdbList.serializer(), resp.text)
        return TmdbPage(
            items = decoded.results
                .filter { it.mediaType != "person" }
                .map { it.toMediaItem() }
                .distinctBy { it.mediaType to it.tmdbId },
            page = requestedPage.coerceAtLeast(1),
            totalPages = decoded.totalPages.coerceAtLeast(requestedPage.coerceAtLeast(1)),
        )
    }

    private fun decodeItems(resp: RawResponse): List<MediaItem> {
        if (!resp.isSuccess) error("HTTP ${resp.status}: TMDB request failed")
        // Multi-search can return people: a person id is not a movie, so
        // dropping it here means no caller can ever open one as a title.
        return json.decodeFromString(TmdbList.serializer(), resp.text).results
            .filter { it.mediaType != "person" }
            .map { it.toMediaItem() }
    }

    private suspend fun getStaticList(path: String): List<MediaItem> =
        decodeItems(uniflixGet(staticListUrl(path, 1)))

    private fun pagedPath(path: String, page: Int): String =
        if (page <= 1) path else path + (if ("?" in path) "&" else "?") + "page=" + page

    /** Page [page] of a static catalog list (pages 1..[STATIC_LIST_MAX_PAGE], R2-only). */
    private suspend fun getListPage(path: String, page: Int): TmdbPage {
        val requested = page.coerceAtLeast(1)
        if (requested > STATIC_LIST_MAX_PAGE) {
            return TmdbPage(items = emptyList(), page = requested, totalPages = STATIC_LIST_MAX_PAGE)
        }
        val decoded = decodePage(uniflixGet(staticListUrl(path, requested)), requested)
        return decoded.copy(totalPages = decoded.totalPages.coerceAtMost(STATIC_LIST_MAX_PAGE))
    }

    suspend fun trendingMovies(): List<MediaItem> =
        getStaticList("/trending/movie")

    suspend fun trendingTv(): List<MediaItem> =
        getStaticList("/trending/tv")

    suspend fun topRatedMovies(): List<MediaItem> =
        getStaticList("/top/movie")

    suspend fun topRatedTv(): List<MediaItem> =
        getStaticList("/top/tv")

    suspend fun discoverMovies(): List<MediaItem> =
        getStaticList("/discover/movie")

    suspend fun discoverTv(): List<MediaItem> =
        getStaticList("/discover/tv")

    /** One discover page (pages 1..5 from R2); [TmdbPage.hasMore] says whether another page exists. */
    suspend fun discoverMoviesPage(page: Int): TmdbPage = getListPage("/discover/movie", page)

    /** One discover page (pages 1..5 from R2); [TmdbPage.hasMore] says whether another page exists. */
    suspend fun discoverTvPage(page: Int): TmdbPage = getListPage("/discover/tv", page)

    /** Free-text search has unbounded keys: always the proxy. */
    suspend fun search(query: String): List<MediaItem> = searchPage(query, 1).items

    /** One search page; [TmdbPage.hasMore] says whether another page exists. */
    suspend fun searchPage(query: String, page: Int): TmdbPage {
        val encoded = java.net.URLEncoder.encode(query, Charsets.UTF_8.name())
        val requested = page.coerceAtLeast(1)
        return decodePage(uniflixGet(url(pagedPath("/search?query=$encoded", requested))), requested)
    }

    suspend fun movieDetail(tmdbId: Int): MediaDetail {
        val resp = catalogGet("/movie/$tmdbId", DETAIL_MAX_AGE_MS)
        if (!resp.isSuccess) error("HTTP ${resp.status}: TMDB request failed")
        val dto = json.decodeFromString(TmdbMovieDetail.serializer(), resp.text)
        val recs = recommendationsOrEmpty { movieRecommendations(tmdbId) }
        return MediaDetail(
            tmdbId = dto.id,
            mediaType = MediaType.MOVIE,
            title = dto.title,
            year = dto.releaseDate?.take(YEAR_LENGTH)?.toIntOrNull(),
            overview = dto.overview,
            posterPath = dto.posterPath,
            backdropPath = dto.backdropPath,
            voteAverage = dto.voteAverage,
            runtimeMinutes = dto.runtime,
            recommendations = recs,
        )
    }

    /** Recommendations are best-effort: their failure never fails the detail itself. */
    private suspend fun recommendationsOrEmpty(call: suspend () -> List<MediaItem>): List<MediaItem> =
        try {
            call()
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught")
            e: Throwable,
        ) {
            Log.status("TmdbApi", "Best-effort recommendations fetch failed: ${e.message}")
            emptyList()
        }

    suspend fun tvDetail(tmdbId: Int): MediaDetail {
        val resp = catalogGet("/tv/$tmdbId", DETAIL_MAX_AGE_MS)
        if (!resp.isSuccess) error("HTTP ${resp.status}: TMDB request failed")
        val dto = json.decodeFromString(TmdbTvDetail.serializer(), resp.text)
        // No TV recommendations on purpose: the server has no
        // /tv/:id/recommendations route (only the movie one exists)
        // and the TV detail payload does not embed recommendations
        // or similar titles, so there is nothing honest to show
        // until the server adds that route. Do not fake it from
        // discover/trending lists.
        return MediaDetail(
            tmdbId = dto.id,
            mediaType = MediaType.TV,
            title = dto.name,
            year = dto.firstAirDate?.take(YEAR_LENGTH)?.toIntOrNull(),
            overview = dto.overview,
            posterPath = dto.posterPath,
            backdropPath = dto.backdropPath,
            voteAverage = dto.voteAverage,
            seasons = dto.seasons.map {
                SeasonSummary(it.seasonNumber, it.name, it.episodeCount, it.posterPath)
            },
        )
    }

    suspend fun seasonEpisodes(tmdbId: Int, season: Int): List<Episode> {
        val resp = catalogGet("/tv/$tmdbId/season/$season", DETAIL_MAX_AGE_MS)
        if (!resp.isSuccess) error("HTTP ${resp.status}: TMDB request failed")
        return json.decodeFromString(TmdbSeason.serializer(), resp.text).episodes
            .sortedBy { it.episodeNumber }
            .map {
                Episode(season, it.episodeNumber, it.name, it.overview, it.stillPath)
            }
    }

    private suspend fun movieRecommendations(tmdbId: Int): List<MediaItem> =
        decodeItems(catalogGet("/movie/$tmdbId/recommendations", DETAIL_MAX_AGE_MS))

    /** Shared constants and helpers for TmdbApi. */
    companion object {
        private const val BASE = "https://api.maproj.org/api/tmdb"
        private const val STATIC_BASE = "${StaticMirror.BASE}/tmdb/v1"

        /** Pages published to R2 per catalog list; lists never paginate past this cap. */
        private const val STATIC_LIST_MAX_PAGE = 5

        /** Title pages are rewritten when fetched after 3 days; refresh weekly. */
        private const val DETAIL_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    }
}

@Serializable
private data class TmdbList(
    val results: List<TmdbItem> = emptyList(),
    val page: Int = 1,
    @SerialName("total_pages") val totalPages: Int = 1,
    @SerialName("total_results") val totalResults: Int = 0,
)

/** One page of a catalog list, with the server-reported page count. */
data class TmdbPage(
    val items: List<MediaItem>,
    val page: Int,
    val totalPages: Int,
) {
    /** True when a page after [page] exists. */
    val hasMore: Boolean get() = page < totalPages
}

@Serializable
private data class TmdbItem(
    val id: Int,
    @SerialName("media_type") val mediaType: String? = null,
    val title: String? = null,
    val name: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    val overview: String = "",
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("vote_average") val voteAverage: Double = 0.0,
) {
    fun toMediaItem(): MediaItem {
        val type = if (mediaType == "tv") MediaType.TV else MediaType.MOVIE
        val date = releaseDate ?: firstAirDate
        return MediaItem(
            tmdbId = id,
            mediaType = type,
            title = title ?: name ?: "",
            year = date?.take(YEAR_LENGTH)?.toIntOrNull(),
            overview = overview,
            posterPath = posterPath,
            backdropPath = backdropPath,
            voteAverage = voteAverage,
        )
    }
}

@Serializable
private data class TmdbMovieDetail(
    val id: Int,
    val title: String,
    @SerialName("release_date") val releaseDate: String? = null,
    val overview: String = "",
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("vote_average") val voteAverage: Double = 0.0,
    val runtime: Int? = null,
)

@Serializable
private data class TmdbTvDetail(
    val id: Int,
    val name: String,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    val overview: String = "",
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("vote_average") val voteAverage: Double = 0.0,
    val seasons: List<TmdbSeasonSummary> = emptyList(),
)

@Serializable
private data class TmdbSeasonSummary(
    @SerialName("season_number") val seasonNumber: Int,
    val name: String,
    @SerialName("episode_count") val episodeCount: Int = 0,
    @SerialName("poster_path") val posterPath: String? = null,
)

@Serializable
private data class TmdbSeason(val episodes: List<TmdbEpisode> = emptyList())

@Serializable
private data class TmdbEpisode(
    @SerialName("episode_number") val episodeNumber: Int,
    val name: String,
    val overview: String = "",
    @SerialName("still_path") val stillPath: String? = null,
)
