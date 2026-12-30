package com.vayunmathur.recorder

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

/** Navigation route serialization round-trips. */
class RouteTest {
    private val json = Json

    @Test
    fun routesRoundTripThroughSerializer() {
        val routes =
            listOf(
                Route.Loading,
                Route.RecordingsList,
                Route.Recording,
                Route.RecordingDetail(id = 42L),
                Route.RenameRecordingDialog(id = 42L, currentTitle = "Memo"),
                Route.DeleteRecordingDialog(id = 42L, title = "Memo"),
            )
        for (route in routes) {
            val encoded = json.encodeToString(Route.serializer(), route)
            val decoded = json.decodeFromString(Route.serializer(), encoded)
            assertEquals(route, decoded)
        }
    }
}
