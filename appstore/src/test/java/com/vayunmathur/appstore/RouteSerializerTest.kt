package com.vayunmathur.appstore
import com.vayunmathur.appstore.ui.tv.TvStoreRoute
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Navigation keys survive serialization: the back stack is saved and
 * restored through these serializers, so every destination — objects
 * and the argument-carrying classes, on both phone and TV — must
 * round-trip to an equal key.
 */
class RouteSerializerTest {
    private val json = Json

    @Test
    fun `phone routes round trip through their serializer`() {
        val browse: Route = Route.Browse("editors-choice")
        val restoredBrowse =
            json.decodeFromString(
                Route.serializer(),
                json.encodeToString(Route.serializer(), browse),
            )
        assertEquals(browse, restoredBrowse)
        assertEquals("editors-choice", assertIs<Route.Browse>(restoredBrowse).sectionId)

        val shots: Route = Route.Screenshots("Example", listOf("https://a/1.png", "https://a/2.png"), 1)
        val restoredShots =
            json.decodeFromString(
                Route.serializer(),
                json.encodeToString(Route.serializer(), shots),
            )
        assertEquals(shots, restoredShots)
        assertEquals(1, assertIs<Route.Screenshots>(restoredShots).index)

        val detail: Route = Route.Detail("com.example.app")
        val restoredDetail =
            json.decodeFromString(
                Route.serializer(),
                json.encodeToString(Route.serializer(), detail),
            )
        assertEquals(detail, restoredDetail)
        assertEquals("com.example.app", assertIs<Route.Detail>(restoredDetail).packageName)

        val deepLinkDetail: Route =
            Route.Detail(
                packageName = "com.logseq.app",
                fromDeepLink = true,
                deepLinkSource = "FDROID",
            )
        val restoredDeepLink =
            json.decodeFromString(
                Route.serializer(),
                json.encodeToString(Route.serializer(), deepLinkDetail),
            )
        assertEquals(deepLinkDetail, restoredDeepLink)

        for (route in listOf<Route>(
            Route.Loading,
            Route.Home,
            Route.Search,
            Route.Library,
            Route.Sources,
        )) {
            val restored =
                json.decodeFromString(
                    Route.serializer(),
                    json.encodeToString(Route.serializer(), route),
                )
            assertEquals(route, restored)
        }
    }

    @Test
    fun `tv routes round trip through their serializer`() {
        val detail: TvStoreRoute = TvStoreRoute.Detail("com.example.app")
        val restoredDetail =
            json.decodeFromString(
                TvStoreRoute.serializer(),
                json.encodeToString(TvStoreRoute.serializer(), detail),
            )
        assertEquals(detail, restoredDetail)
        assertEquals("com.example.app", assertIs<TvStoreRoute.Detail>(restoredDetail).packageName)

        val browse: TvStoreRoute = TvStoreRoute.Browse("recent")
        assertEquals(
            browse,
            json.decodeFromString(
                TvStoreRoute.serializer(),
                json.encodeToString(TvStoreRoute.serializer(), browse),
            ),
        )
        for (route in listOf<TvStoreRoute>(
            TvStoreRoute.Home,
            TvStoreRoute.Search,
            TvStoreRoute.Updates,
            TvStoreRoute.Library,
            TvStoreRoute.Sources,
        )) {
            val restored =
                json.decodeFromString(
                    TvStoreRoute.serializer(),
                    json.encodeToString(TvStoreRoute.serializer(), route),
                )
            assertEquals(route, restored)
        }
    }
}
