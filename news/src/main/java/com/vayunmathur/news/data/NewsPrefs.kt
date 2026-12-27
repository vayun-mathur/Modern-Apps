package com.vayunmathur.news.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.news.domain.CuratedFeed
import com.vayunmathur.news.domain.CuratedFeedCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.newsDataStore by preferencesDataStore(
    name = "news",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** Cache-coherence state, kept out of the backed-up user prefs (see data_extraction_rules). */
private val Context.newsFeedCacheDataStore by preferencesDataStore(
    name = "news_feed_cache",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Cache-coherence validators for the server feed last merged into Room
 * (stored in the non-backed-up `news_feed_cache` DataStore).
 */
data class ServerFeedCacheMeta(
    val stamp: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    /** Sorted comma-joined primary language subtags ingested for this feed snapshot, or null for all. */
    val languages: String? = null,
) {
    val isEmpty: Boolean get() = stamp == null && etag == null && lastModified == null
}

/** Combined user feed preferences read in one DataStore emission. */
data class FeedPrefsSnapshot(
    val localLocation: String? = null,
    val curatedFeeds: List<CuratedFeed> = emptyList(),
)

/**
 * The app's only preferences owner. Reader settings and the Local
 * news location live in the `news` DataStore (the file platform backup
 * carries); the last-merged server-feed stamp and HTTP conditional-GET
 * validators (`ETag`, `Last-Modified`) live in the separate
 * `news_feed_cache` DataStore, which backup excludes, so restored
 * cache metadata can never claim a feed is merged into an empty DB.
 * A corrupt DataStore file reads as the documented
 * defaults (17sp sans, no location) instead of crashing — see the
 * catch in [safeData].
 *
 * There is no per-source enable/disable any more: every source is
 * always in the corpus, and categories + search are the filters.
 * Retired keys (see [NewsLegacyPrefs]) are never read;
 * [clearLegacySourcePrefs] removes them when present so stale values
 * cannot linger or crash anything. Only current preferences are
 * declared here; retired keys live with their cleanup owner.
 */
class NewsPrefs(
    context: Context,
) {
    private val appContext = context.applicationContext

    private val safeData: Flow<Preferences> =
        appContext.newsDataStore.data.catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    private val safeFeedCacheData: Flow<Preferences> =
        appContext.newsFeedCacheDataStore.data.catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    val readerTextSp: Flow<Int> = safeData.map { (it[TEXT_SP] ?: DEFAULT_TEXT_SP).coerceIn(MIN_TEXT_SP, MAX_TEXT_SP) }
    val readerSerif: Flow<Boolean> = safeData.map { it[SERIF] ?: false }

    /**
     * Manually picked Local news location (a catalog region string or a
     * free place name the user typed); null when unset, in which case all
     * local sources are equal. This is a preference only — never device
     * location. Blank stored values read as unset.
     */
    val localLocation: Flow<String?> = safeData.map { it[LOCAL_LOCATION]?.takeIf { v -> v.isNotBlank() } }

    /** User-created saved boolean curated feeds; corrupt JSON recovers to empty. */
    val curatedFeeds: Flow<List<CuratedFeed>> = safeData.map { CuratedFeedCodec.decode(it[CURATED_FEEDS]) }

    /** Combined local-location + curated-feeds view read from one DataStore emission. */
    val feedPrefs: Flow<FeedPrefsSnapshot> =
        safeData.map { prefs ->
            FeedPrefsSnapshot(
                localLocation = prefs[LOCAL_LOCATION]?.takeIf { v -> v.isNotBlank() },
                curatedFeeds = CuratedFeedCodec.decode(prefs[CURATED_FEEDS]),
            )
        }

    /**
     * `generated_at` stamp of the server feed last merged into Room.
     * A refresh whose downloaded feed carries the same stamp skips the
     * parse and Room re-publish entirely (see NewsRepository); null
     * until the first successful server-feed merge.
     */
    val serverFeedStamp: Flow<String?> = safeFeedCacheData.map { it[SERVER_FEED_STAMP]?.takeIf { v -> v.isNotBlank() } }

    /** HTTP `ETag` of the binary server feed last merged into Room; null until stored. */
    val serverFeedEtag: Flow<String?> = safeFeedCacheData.map { it[SERVER_FEED_ETAG]?.takeIf { v -> v.isNotBlank() } }

    /** HTTP `Last-Modified` of the binary server feed last merged into Room; null until stored. */
    val serverFeedLastModified: Flow<String?> =
        safeFeedCacheData.map { it[SERVER_FEED_LAST_MODIFIED]?.takeIf { v -> v.isNotBlank() } }

    /** All persisted server-feed cache validators read together from `news_feed_cache`. */
    val serverFeedCacheMeta: Flow<ServerFeedCacheMeta> =
        safeFeedCacheData.map { prefs ->
            ServerFeedCacheMeta(
                stamp = prefs[SERVER_FEED_STAMP]?.takeIf { it.isNotBlank() },
                etag = prefs[SERVER_FEED_ETAG]?.takeIf { it.isNotBlank() },
                lastModified = prefs[SERVER_FEED_LAST_MODIFIED]?.takeIf { it.isNotBlank() },
                languages = prefs[SERVER_FEED_LANGUAGES]?.takeIf { it.isNotBlank() },
            )
        }

    /** Persists the last-merged server feed stamp; null or blank clears all feed cache validators. */
    suspend fun setServerFeedStamp(stamp: String?) {
        appContext.newsFeedCacheDataStore.edit { prefs ->
            val trimmed = stamp?.trim().orEmpty()
            if (trimmed.isEmpty()) {
                prefs.remove(SERVER_FEED_STAMP)
                prefs.remove(SERVER_FEED_ETAG)
                prefs.remove(SERVER_FEED_LAST_MODIFIED)
                prefs.remove(SERVER_FEED_LANGUAGES)
            } else {
                prefs[SERVER_FEED_STAMP] = trimmed
            }
        }
    }

    /** Persists all server-feed cache validators atomically; blank/null fields are removed. */
    suspend fun setServerFeedCacheMeta(meta: ServerFeedCacheMeta) {
        appContext.newsFeedCacheDataStore.edit { prefs ->
            val stamp = meta.stamp?.trim().orEmpty()
            val etag = meta.etag?.trim().orEmpty()
            val lastModified = meta.lastModified?.trim().orEmpty()
            val languages = meta.languages?.trim().orEmpty()
            if (stamp.isEmpty()) prefs.remove(SERVER_FEED_STAMP) else prefs[SERVER_FEED_STAMP] = stamp
            if (etag.isEmpty()) prefs.remove(SERVER_FEED_ETAG) else prefs[SERVER_FEED_ETAG] = etag
            if (lastModified.isEmpty()) {
                prefs.remove(SERVER_FEED_LAST_MODIFIED)
            } else {
                prefs[SERVER_FEED_LAST_MODIFIED] = lastModified
            }
            if (languages.isEmpty()) {
                prefs.remove(SERVER_FEED_LANGUAGES)
            } else {
                prefs[SERVER_FEED_LANGUAGES] = languages
            }
        }
    }

    /** Drops retired preference state when present, skipping the DataStore write when already clean. */
    suspend fun clearLegacySourcePrefs() {
        val current = safeData.first()
        if (!current.contains(NewsLegacyPrefs.DISABLED_SOURCES) && !current.contains(NewsLegacyPrefs.FEED_SORT)) {
            return
        }
        appContext.newsDataStore.edit { prefs ->
            if (prefs.contains(NewsLegacyPrefs.DISABLED_SOURCES)) {
                prefs.remove(NewsLegacyPrefs.DISABLED_SOURCES)
            }
            if (prefs.contains(NewsLegacyPrefs.FEED_SORT)) prefs.remove(NewsLegacyPrefs.FEED_SORT)
        }
    }

    suspend fun setReaderTextSp(sp: Int) {
        appContext.newsDataStore.edit { it[TEXT_SP] = sp.coerceIn(MIN_TEXT_SP, MAX_TEXT_SP) }
    }

    suspend fun setReaderSerif(serif: Boolean) {
        appContext.newsDataStore.edit { it[SERIF] = serif }
    }

    /** Persists the Local news location; null or blank clears it (unset). */
    suspend fun setLocalLocation(location: String?) {
        appContext.newsDataStore.edit { prefs ->
            val trimmed = location?.trim().orEmpty()
            if (trimmed.isEmpty()) prefs.remove(LOCAL_LOCATION) else prefs[LOCAL_LOCATION] = trimmed
        }
    }

    /** Inserts or updates [feed] by its `id` in the persisted curated-feeds list. */
    suspend fun upsertCuratedFeed(feed: CuratedFeed) {
        val cleanName = feed.name.trim()
        val cleanQuery = feed.query.trim()
        if (feed.id.isBlank() || cleanName.isEmpty() || cleanQuery.isEmpty()) return
        val normalized = feed.copy(name = cleanName, query = cleanQuery)
        appContext.newsDataStore.edit { prefs ->
            val existing = CuratedFeedCodec.decode(prefs[CURATED_FEEDS])
            val idx = existing.indexOfFirst { it.id == normalized.id }
            val updated =
                if (idx >= 0) {
                    existing.toMutableList().apply { this[idx] = normalized }
                } else {
                    existing + normalized
                }
            prefs[CURATED_FEEDS] = CuratedFeedCodec.encode(updated)
        }
    }

    /** Removes the curated feed with [id]; removes the key when the list becomes empty. */
    suspend fun deleteCuratedFeed(id: String) {
        appContext.newsDataStore.edit { prefs ->
            val existing = CuratedFeedCodec.decode(prefs[CURATED_FEEDS])
            val updated = existing.filterNot { it.id == id }
            if (updated.isEmpty()) {
                prefs.remove(CURATED_FEEDS)
            } else {
                prefs[CURATED_FEEDS] = CuratedFeedCodec.encode(updated)
            }
        }
    }

    /** Replaces the persisted curated-feeds list; an empty list clears the key. */
    suspend fun setCuratedFeeds(feeds: List<CuratedFeed>) {
        val clean =
            feeds.mapNotNull { feed ->
                val name = feed.name.trim()
                val query = feed.query.trim()
                if (feed.id.isBlank() || name.isEmpty() || query.isEmpty()) {
                    null
                } else {
                    feed.copy(name = name, query = query)
                }
            }
        appContext.newsDataStore.edit { prefs ->
            if (clean.isEmpty()) {
                prefs.remove(CURATED_FEEDS)
            } else {
                prefs[CURATED_FEEDS] = CuratedFeedCodec.encode(clean)
            }
        }
    }

    /** Default and bounding constants for reader preferences and DataStore keys. */
    companion object {
        const val DEFAULT_TEXT_SP = 17
        const val MIN_TEXT_SP = 13
        const val MAX_TEXT_SP = 24
        private val LOCAL_LOCATION = stringPreferencesKey("local_location")
        private val CURATED_FEEDS = stringPreferencesKey("curated_feeds")
        private val SERVER_FEED_STAMP = stringPreferencesKey("server_feed_stamp")
        private val SERVER_FEED_ETAG = stringPreferencesKey("server_feed_etag")
        private val SERVER_FEED_LAST_MODIFIED = stringPreferencesKey("server_feed_last_modified")
        private val SERVER_FEED_LANGUAGES = stringPreferencesKey("server_feed_languages")
        private val TEXT_SP = intPreferencesKey("reader_text_sp")
        private val SERIF = booleanPreferencesKey("reader_serif")
    }
}
