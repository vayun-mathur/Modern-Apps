package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Round-trip, atomic overwrite, and corruption recovery for [CatalogDiskCache]. */
@RunWith(RobolectricTestRunner::class)
class CatalogDiskCacheTest {
    private lateinit var tempDir: File
    private lateinit var cache: CatalogDiskCache

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("uniflix-catalog-cache-test").toFile()
        cache = CatalogDiskCache(tempDir)
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun movie(
        id: Int,
        title: String,
    ) = MediaItem(
        tmdbId = id,
        mediaType = MediaType.MOVIE,
        title = title,
        year = 2024,
        overview = "Overview $id",
        posterPath = "/poster-$id.jpg",
        backdropPath = "/backdrop-$id.jpg",
        voteAverage = 7.8,
    )

    private fun show(
        id: Int,
        title: String,
    ) = MediaItem(
        tmdbId = id,
        mediaType = MediaType.TV,
        title = title,
        year = 2025,
        overview = "Show $id",
        posterPath = "/tv-$id.jpg",
        backdropPath = null,
        voteAverage = 8.4,
    )

    @Test
    fun missingFiles_returnNull() {
        assertNull(cache.readHome())
        assertNull(cache.readBrowseMovies())
        assertNull(cache.readBrowseTv())
    }

    @Test
    fun homeRoundTrip_preservesAllFourRowsWithoutTempLeftovers() {
        val snapshot =
            CachedHomeCatalog(
                trendingMovies = listOf(movie(1, "Trending One")),
                trendingTv = listOf(show(2, "Trending Show")),
                topMovies = listOf(movie(3, "Top One"), movie(4, "Top Two")),
                topTv = listOf(show(5, "Top Show")),
            )
        cache.writeHome(snapshot)

        val restored = cache.readHome()
        assertNotNull(restored)
        assertEquals(snapshot, restored)
        assertTrue(restored.hasAnyItems)
        assertFalse(File(tempDir, "${cache.homeFile().name}.tmp").exists())
    }

    @Test
    fun browsePagesRoundTrip_independentlyAndClampTotalPages() {
        val moviesPage =
            CachedBrowsePage(
                items = listOf(movie(10, "Browse Film")),
                totalPages = 5,
            )
        val tvPage =
            CachedBrowsePage(
                items = listOf(show(20, "Browse Series")),
                totalPages = 0,
            )
        cache.writeBrowseMovies(moviesPage)
        cache.writeBrowseTv(tvPage)

        val restoredMovies = cache.readBrowseMovies()
        val restoredTv = cache.readBrowseTv()
        assertNotNull(restoredMovies)
        assertNotNull(restoredTv)
        assertEquals(listOf(movie(10, "Browse Film")), restoredMovies.items)
        assertEquals(5, restoredMovies.totalPages)
        assertEquals(listOf(show(20, "Browse Series")), restoredTv.items)
        assertEquals(1, restoredTv.totalPages)
    }

    @Test
    fun corruptFiles_returnNullWithoutThrowingAndCleanUp() {
        cache.homeFile().writeText("{not valid json")
        cache.browseMoviesFile().writeText("{\"version\":1,\"items\":[{\"tmdbId\":\"oops\"}]}")
        cache.browseTvFile().writeText("")

        assertNull(cache.readHome())
        assertNull(cache.readBrowseMovies())
        assertNull(cache.readBrowseTv())
        assertFalse(cache.homeFile().exists())
        assertFalse(cache.browseMoviesFile().exists())
        assertFalse(cache.browseTvFile().exists())
    }

    @Test
    fun unsupportedVersion_returnsNullAndCleansUp() {
        cache.homeFile().writeText("""{"version":999,"trendingMovies":[]}""")
        cache.browseMoviesFile().writeText("""{"version":999,"items":[],"totalPages":2}""")

        assertNull(cache.readHome())
        assertNull(cache.readBrowseMovies())
        assertFalse(cache.homeFile().exists())
        assertFalse(cache.browseMoviesFile().exists())
    }

    @Test
    fun overwriteAndClear_workAtomically() {
        cache.writeHome(CachedHomeCatalog(trendingMovies = listOf(movie(1, "Old"))))
        cache.writeHome(CachedHomeCatalog(trendingMovies = listOf(movie(2, "New"))))
        assertEquals(listOf("New"), cache.readHome()?.trendingMovies?.map { it.title })

        cache.writeBrowseMovies(CachedBrowsePage(items = listOf(movie(3, "Film")), totalPages = 2))
        cache.writeBrowseTv(CachedBrowsePage(items = listOf(show(4, "Show")), totalPages = 3))
        cache.clear()
        assertNull(cache.readHome())
        assertNull(cache.readBrowseMovies())
        assertNull(cache.readBrowseTv())
    }
}
