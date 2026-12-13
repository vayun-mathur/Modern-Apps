package com.vayunmathur.uniflix.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.uniflix.domain.MediaItem
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import java.io.File

private const val TAG = "CatalogDiskCache"
private const val CACHE_VERSION = 1
private const val HOME_CACHE_FILE = "tmdb_home_cache.json"
private const val BROWSE_MOVIES_CACHE_FILE = "tmdb_browse_movies_p1_cache.json"
private const val BROWSE_TV_CACHE_FILE = "tmdb_browse_tv_p1_cache.json"

/** Snapshot of the four TMDB Home catalog rows persisted in app cache. */
@Serializable
data class CachedHomeCatalog(
    val version: Int = CACHE_VERSION,
    val trendingMovies: List<MediaItem> = emptyList(),
    val trendingTv: List<MediaItem> = emptyList(),
    val topMovies: List<MediaItem> = emptyList(),
    val topTv: List<MediaItem> = emptyList(),
) {
    /** True when at least one Home row holds cached items. */
    val hasAnyItems: Boolean
        get() =
            trendingMovies.isNotEmpty() ||
                trendingTv.isNotEmpty() ||
                topMovies.isNotEmpty() ||
                topTv.isNotEmpty()
}

/** Snapshot of page 1 of a TMDB Browse discover grid persisted in app cache. */
@Serializable
data class CachedBrowsePage(
    val version: Int = CACHE_VERSION,
    val items: List<MediaItem> = emptyList(),
    val totalPages: Int = 1,
)

/**
 * Lightweight stale-while-revalidate JSON disk cache for TMDB Home rows and
 * Browse page-1 grids under `context.cacheDir` (excluded from Android backup).
 *
 * All reads and writes are serialized under a shared lock, written atomically
 * via a sibling `.tmp` file, and non-throwing: missing, incompatible, or
 * corrupt files are ignored and cleaned up rather than failing startup.
 */
class CatalogDiskCache(
    private val cacheDir: File,
) {
    constructor(context: Context) : this((context.applicationContext ?: context).cacheDir)

    internal fun homeFile(): File = File(cacheDir, HOME_CACHE_FILE)

    internal fun browseMoviesFile(): File = File(cacheDir, BROWSE_MOVIES_CACHE_FILE)

    internal fun browseTvFile(): File = File(cacheDir, BROWSE_TV_CACHE_FILE)

    fun readHome(): CachedHomeCatalog? =
        readAtomic(homeFile(), CachedHomeCatalog.serializer()) { it.version == CACHE_VERSION }

    fun writeHome(snapshot: CachedHomeCatalog) {
        val normalized = snapshot.copy(version = CACHE_VERSION)
        writeAtomic(homeFile(), CachedHomeCatalog.serializer(), normalized)
    }

    fun readBrowseMovies(): CachedBrowsePage? = readBrowsePage(browseMoviesFile())

    fun writeBrowseMovies(page: CachedBrowsePage) {
        writeBrowsePage(browseMoviesFile(), page)
    }

    fun readBrowseTv(): CachedBrowsePage? = readBrowsePage(browseTvFile())

    fun writeBrowseTv(page: CachedBrowsePage) {
        writeBrowsePage(browseTvFile(), page)
    }

    fun clear() {
        synchronized(ioLock) {
            listOf(homeFile(), browseMoviesFile(), browseTvFile()).forEach { file ->
                runCatching {
                    file.delete()
                    File(file.parentFile, "${file.name}.tmp").delete()
                }.onFailure { error ->
                    Log.status(TAG, "Failed clearing ${file.name}: ${error.message}")
                }
            }
        }
    }

    private fun readBrowsePage(file: File): CachedBrowsePage? =
        readAtomic(file, CachedBrowsePage.serializer()) { it.version == CACHE_VERSION }
            ?.let { it.copy(totalPages = it.totalPages.coerceAtLeast(1)) }

    private fun writeBrowsePage(
        file: File,
        page: CachedBrowsePage,
    ) {
        val normalized =
            page.copy(
                version = CACHE_VERSION,
                totalPages = page.totalPages.coerceAtLeast(1),
            )
        writeAtomic(file, CachedBrowsePage.serializer(), normalized)
    }

    private fun <T> readAtomic(
        file: File,
        deserializer: DeserializationStrategy<T>,
        isSupported: (T) -> Boolean,
    ): T? =
        synchronized(ioLock) {
            if (!file.exists()) return@synchronized null
            try {
                val decoded = json.decodeFromString(deserializer, file.readText(Charsets.UTF_8))
                if (!isSupported(decoded)) {
                    runCatching { file.delete() }
                    return@synchronized null
                }
                decoded
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                Log.status(TAG, "Ignoring corrupt catalog cache ${file.name}: ${e.message}")
                runCatching { file.delete() }
                null
            }
        }

    private fun <T> writeAtomic(
        file: File,
        serializer: SerializationStrategy<T>,
        value: T,
    ) {
        synchronized(ioLock) {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            try {
                file.parentFile?.mkdirs()
                val encoded = json.encodeToString(serializer, value)
                tmp.writeText(encoded, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.delete()
                    if (!tmp.renameTo(file)) {
                        file.writeText(encoded, Charsets.UTF_8)
                        tmp.delete()
                    }
                }
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                Log.status(TAG, "Failed writing catalog cache ${file.name}: ${e.message}")
                runCatching { tmp.delete() }
            }
        }
    }

    /** Shared serializer and I/O lock for [CatalogDiskCache]. */
    companion object {
        private val ioLock = Any()
        private val json = Json { ignoreUnknownKeys = true }
    }
}
