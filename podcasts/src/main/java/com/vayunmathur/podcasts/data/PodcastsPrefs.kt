package com.vayunmathur.podcasts.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.podcasts.domain.PlaybackDomain
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.podcastsDataStore by preferencesDataStore(
    name = "podcasts",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** Non-backed-up conditional-GET validators for `static.maproj.org/podcasts/v1/catalog.json`. */
private val Context.podcastsCatalogCacheDataStore by preferencesDataStore(
    name = "podcasts_catalog_cache",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** Persisted conditional-GET validators for the first-party static podcast catalog. */
data class CatalogCacheMeta(
    val generatedAt: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
)

/** Persisted metadata for the downloaded offline 853k-feed SQLite + FTS5 search index. */
data class SearchIndexMeta(
    val version: String = "",
    val sha256: String = "",
    val feedCount: Long = 0L,
    val installedAtMillis: Long = 0L,
) {
    val isInstalled: Boolean get() = version.isNotBlank() && feedCount > 0L
}

/**
 * The app's single preferences owner. User playback settings live in the backed-up
 * `podcasts` DataStore; server catalog validators live in the excluded
 * `podcasts_catalog_cache` DataStore. Corrupt files recover cleanly to defaults.
 */
class PodcastsPrefs(
    context: Context,
) {
    private val appContext = context.applicationContext

    private val safeUserData: Flow<Preferences> =
        appContext.podcastsDataStore.data.catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    private val safeCacheData: Flow<Preferences> =
        appContext.podcastsCatalogCacheDataStore.data.catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    /** Default playback speed applied to newly played podcast episodes (`0.5×`–`3.0×`). */
    val defaultPlaybackSpeed: Flow<Float> =
        safeUserData.map { prefs ->
            PlaybackDomain.clampSpeed(prefs[DEFAULT_SPEED] ?: PlaybackDomain.DEFAULT_SPEED)
        }

    /** Skip-backward jump in seconds (default 15s). */
    val skipBackSeconds: Flow<Int> =
        safeUserData.map { prefs ->
            (prefs[SKIP_BACK_SEC] ?: PlaybackDomain.DEFAULT_SKIP_BACK_SEC).coerceIn(MIN_SKIP_SEC, MAX_SKIP_SEC)
        }

    /** Skip-forward jump in seconds (default 30s). */
    val skipForwardSeconds: Flow<Int> =
        safeUserData.map { prefs ->
            (prefs[SKIP_FORWARD_SEC] ?: PlaybackDomain.DEFAULT_SKIP_FORWARD_SEC).coerceIn(MIN_SKIP_SEC, MAX_SKIP_SEC)
        }

    /** Whether finished downloaded episodes are automatically deleted from app storage. */
    val autoDeletePlayed: Flow<Boolean> =
        safeUserData.map { prefs -> prefs[AUTO_DELETE_PLAYED] ?: true }

    /** HTTP cache validators for `static.maproj.org/podcasts/v1/catalog.json`. */
    val catalogCacheMeta: Flow<CatalogCacheMeta> =
        safeCacheData.map { prefs ->
            CatalogCacheMeta(
                generatedAt = prefs[CATALOG_STAMP]?.takeIf { it.isNotBlank() },
                etag = prefs[CATALOG_ETAG]?.takeIf { it.isNotBlank() },
                lastModified = prefs[CATALOG_LAST_MODIFIED]?.takeIf { it.isNotBlank() },
            )
        }

    /** Current snapshot of [catalogCacheMeta]. */
    suspend fun readCatalogCacheMeta(): CatalogCacheMeta = catalogCacheMeta.first()

    /** Installed metadata for the downloaded offline SQLite + FTS5 search index. */
    val searchIndexMeta: Flow<SearchIndexMeta> =
        safeCacheData.map { prefs ->
            SearchIndexMeta(
                version = prefs[SEARCH_INDEX_VERSION].orEmpty(),
                sha256 = prefs[SEARCH_INDEX_SHA256].orEmpty(),
                feedCount = prefs[SEARCH_INDEX_FEED_COUNT] ?: 0L,
                installedAtMillis = prefs[SEARCH_INDEX_INSTALLED_AT] ?: 0L,
            )
        }

    /** Current snapshot of [searchIndexMeta]. */
    suspend fun readSearchIndexMeta(): SearchIndexMeta = searchIndexMeta.first()

    /** Updates [defaultPlaybackSpeed], clamped to `[0.5, 3.0]`. */
    suspend fun setDefaultPlaybackSpeed(speed: Float) {
        appContext.podcastsDataStore.edit { it[DEFAULT_SPEED] = PlaybackDomain.clampSpeed(speed) }
    }

    /** Updates [skipBackSeconds]. */
    suspend fun setSkipBackSeconds(seconds: Int) {
        appContext.podcastsDataStore.edit { it[SKIP_BACK_SEC] = seconds.coerceIn(MIN_SKIP_SEC, MAX_SKIP_SEC) }
    }

    /** Updates [skipForwardSeconds]. */
    suspend fun setSkipForwardSeconds(seconds: Int) {
        appContext.podcastsDataStore.edit { it[SKIP_FORWARD_SEC] = seconds.coerceIn(MIN_SKIP_SEC, MAX_SKIP_SEC) }
    }

    /** Updates [autoDeletePlayed]. */
    suspend fun setAutoDeletePlayed(enabled: Boolean) {
        appContext.podcastsDataStore.edit { it[AUTO_DELETE_PLAYED] = enabled }
    }

    /** Persists or clears the static catalog HTTP validators. */
    suspend fun setCatalogCacheMeta(meta: CatalogCacheMeta) {
        appContext.podcastsCatalogCacheDataStore.edit { prefs ->
            val stamp = meta.generatedAt?.trim().orEmpty()
            val etag = meta.etag?.trim().orEmpty()
            val lastMod = meta.lastModified?.trim().orEmpty()
            if (stamp.isEmpty()) prefs.remove(CATALOG_STAMP) else prefs[CATALOG_STAMP] = stamp
            if (etag.isEmpty()) prefs.remove(CATALOG_ETAG) else prefs[CATALOG_ETAG] = etag
            if (lastMod.isEmpty()) prefs.remove(CATALOG_LAST_MODIFIED) else prefs[CATALOG_LAST_MODIFIED] = lastMod
        }
    }

    /** Clears stored catalog cache validators so the next sync fetches fresh data. */
    suspend fun clearCatalogCacheMeta() {
        setCatalogCacheMeta(CatalogCacheMeta())
    }

    /** Persists installed offline search directory metadata in the non-backed-up cache store. */
    suspend fun setSearchIndexMeta(meta: SearchIndexMeta) {
        appContext.podcastsCatalogCacheDataStore.edit { prefs ->
            val ver = meta.version.trim()
            val sha = meta.sha256.trim()
            if (ver.isEmpty()) prefs.remove(SEARCH_INDEX_VERSION) else prefs[SEARCH_INDEX_VERSION] = ver
            if (sha.isEmpty()) prefs.remove(SEARCH_INDEX_SHA256) else prefs[SEARCH_INDEX_SHA256] = sha
            if (meta.feedCount <= 0L) {
                prefs.remove(SEARCH_INDEX_FEED_COUNT)
            } else {
                prefs[SEARCH_INDEX_FEED_COUNT] = meta.feedCount
            }
            if (meta.installedAtMillis <= 0L) {
                prefs.remove(SEARCH_INDEX_INSTALLED_AT)
            } else {
                prefs[SEARCH_INDEX_INSTALLED_AT] = meta.installedAtMillis
            }
        }
    }

    /** Clears installed offline search directory metadata. */
    suspend fun clearSearchIndexMeta() {
        setSearchIndexMeta(SearchIndexMeta())
    }

    /** Bounds and DataStore preference keys for [PodcastsPrefs]. */
    companion object {
        const val MIN_SKIP_SEC = 5
        const val MAX_SKIP_SEC = 90
        val SKIP_BACK_OPTIONS: List<Int> = listOf(5, 10, 15, 30, 45)
        val SKIP_FORWARD_OPTIONS: List<Int> = listOf(10, 15, 30, 45, 60)

        private val DEFAULT_SPEED = floatPreferencesKey("default_playback_speed")
        private val SKIP_BACK_SEC = intPreferencesKey("skip_back_seconds")
        private val SKIP_FORWARD_SEC = intPreferencesKey("skip_forward_seconds")
        private val AUTO_DELETE_PLAYED = booleanPreferencesKey("auto_delete_played")
        private val CATALOG_STAMP = stringPreferencesKey("catalog_generated_at")
        private val CATALOG_ETAG = stringPreferencesKey("catalog_etag")
        private val CATALOG_LAST_MODIFIED = stringPreferencesKey("catalog_last_modified")
        private val SEARCH_INDEX_VERSION = stringPreferencesKey("search_index_version")
        private val SEARCH_INDEX_SHA256 = stringPreferencesKey("search_index_sha256")
        private val SEARCH_INDEX_FEED_COUNT = longPreferencesKey("search_index_feed_count")
        private val SEARCH_INDEX_INSTALLED_AT = longPreferencesKey("search_index_installed_at")
    }
}
