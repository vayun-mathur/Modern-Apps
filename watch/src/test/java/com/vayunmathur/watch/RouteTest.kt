package com.vayunmathur.watch

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class RouteTest {
    @Test
    fun `every route is a nav key and round-trips through json`() {
        val routes: List<Route> = listOf(Route.Loading, Route.Status, Route.Media, Route.Faces, Route.Bootstrap)
        for (route in routes) {
            val navKey: NavKey = route
            assertEquals(route, navKey)
            val encoded = Json.encodeToString(Route.serializer(), route)
            assertEquals(route, Json.decodeFromString(Route.serializer(), encoded))
        }
    }
}
