package com.vayunmathur.watch

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RouteTest {
    @Test
    fun `loading route is a nav key and round-trips through json`() {
        assertTrue(Route.Loading is NavKey)
        val encoded = Json.encodeToString(Route.serializer(), Route.Loading)
        assertEquals(Route.Loading, Json.decodeFromString(Route.serializer(), encoded))
    }

    @Test
    fun `status route is a nav key`() {
        assertTrue(Route.Status is NavKey)
    }

    @Test
    fun `faces route is a nav key`() {
        assertTrue(Route.Faces is NavKey)
    }
}
