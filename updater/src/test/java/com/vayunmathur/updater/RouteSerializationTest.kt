package com.vayunmathur.updater

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

class RouteSerializationTest {

    @Test
    fun `every route round-trips through its nav-key serializer`() {
        for (route in listOf(Route.Loading, Route.Home)) {
            val encoded = Json.encodeToString(Route.serializer(), route)
            val decoded = Json.decodeFromString(Route.serializer(), encoded)
            assertEquals(route, decoded)
        }
        val encodedLoading = Json.encodeToString(Route.Loading.serializer(), Route.Loading)
        assertEquals(Route.Loading, Json.decodeFromString(Route.Loading.serializer(), encodedLoading))
        val encodedHome = Json.encodeToString(Route.Home.serializer(), Route.Home)
        assertEquals(Route.Home, Json.decodeFromString(Route.Home.serializer(), encodedHome))
    }
}
