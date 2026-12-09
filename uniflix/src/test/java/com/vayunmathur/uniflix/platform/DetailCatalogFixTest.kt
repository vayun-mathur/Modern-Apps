package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.uniflix.data.TmdbApi
import com.vayunmathur.uniflix.data.UniflixDatabase
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.fakeHttpResponse
import com.vayunmathur.uniflix.data.uniflixTransport
import com.vayunmathur.uniflix.domain.MediaType
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/** C6: episode ordering, specials, per-season isolation; S2: no TV recommendations route. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DetailCatalogFixTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private var seasonFails = false
    private val requestedUrls = mutableListOf<String>()

    @BeforeTest fun setUp() {
        FakeAndroidKeyStore.install()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
        com.vayunmathur.library.util.databases[UniflixDatabase::class] = db
        UniflixRepository.resetInstanceForTest()
        seasonFails = false
        requestedUrls.clear()
        uniflixTransport = { url ->
            requestedUrls += url
            when {
                url.contains("/tv/20/season/0") ->
                    fakeHttpResponse(200, "{\"episodes\":[{\"episode_number\":1,\"name\":\"Special One\"}]}")
                url.contains("/tv/20/season/") && seasonFails -> fakeHttpResponse(500, "{}")
                url.contains("/tv/20/season/") ->
                    fakeHttpResponse(
                        200,
                        "{\"episodes\":[{\"episode_number\":2,\"name\":\"Second\"},{\"episode_number\":1,\"name\":\"Pilot\"}]}",
                    )
                url.contains("/tv/20") -> fakeHttpResponse(
                    200,
                    "{\"id\":20,\"name\":\"Detail Show\",\"first_air_date\":\"2022-02-02\"," +
                        "\"seasons\":[{\"season_number\":0,\"name\":\"Specials\",\"episode_count\":1}," +
                        "{\"season_number\":1,\"name\":\"Season 1\",\"episode_count\":2}]}",
                )
                else -> fakeHttpResponse(404, "{}")
            }
        }
    }

    @AfterTest fun tearDown() { Dispatchers.resetMain(); uniflixTransport = null }

    private fun await(cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (cond()) return true
            Thread.sleep(20)
        }
        return cond()
    }

    @Test fun tvDetail_episodesSorted_andNeverCallsMissingTvRecommendationsRoute() = runBlocking {
        val api = TmdbApi()
        val show = api.tvDetail(20)
        // The server has no /tv/:id/recommendations route and the TV
        // detail payload embeds none: recommendations stay empty and
        // the doomed route is not even requested.
        assertTrue(show.recommendations.isEmpty())
        assertTrue(
            requestedUrls.none { it.contains("/tv/20/recommendations") },
            "urls=$requestedUrls",
        )
        assertEquals(listOf(0, 1), show.seasons.map { it.seasonNumber })
        val episodes = api.seasonEpisodes(20, 1)
        assertEquals(listOf(1, 2), episodes.map { it.episodeNumber })
        assertEquals(listOf("Pilot", "Second"), episodes.map { it.name })
    }

    @Test fun detail_seasonFailure_doesNotKillTvDetail_andSpecialsSelectable() {
        seasonFails = true
        val vm = DetailViewModel(app)
        vm.load(MediaType.TV, 20)
        assertTrue(await { vm.state.detail?.title == "Detail Show" && !vm.state.loading }, "state=${vm.state}")
        assertTrue(vm.state.episodes.isEmpty())
        assertEquals(listOf(0, 1), vm.state.detail!!.seasons.map { it.seasonNumber })
        seasonFails = false
        vm.selectSeason(20, 0)
        assertTrue(await { vm.state.selectedSeason == 0 && vm.state.episodes.size == 1 }, "state=${vm.state}")
        assertEquals("Special One", vm.state.episodes.single().name)
    }

    @Test fun resolveTitle_usesLastLoadedDetailWhenRefetchFails() {
        val vm = DetailViewModel(app)
        vm.load(MediaType.TV, 20)
        assertTrue(await { vm.state.detail?.title == "Detail Show" }, "state=${vm.state}")
        assertEquals("Detail Show" to 2022, vm.cachedCatalogTitle(20, MediaType.TV))
        // The catalog now fails: a fresh fetch would give a plugin an
        // empty title, but the loaded detail is already known.
        uniflixTransport = { throw java.io.IOException("offline") }
        val resolved = kotlinx.coroutines.runBlocking { vm.catalogTitleForResolve(20, MediaType.TV) }
        assertEquals("Detail Show" to 2022, resolved)
        val uncached = kotlinx.coroutines.runBlocking { vm.catalogTitleForResolve(99, MediaType.TV) }
        assertEquals(null, uncached)
    }
}
