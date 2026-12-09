package com.vayunmathur.library.wearlink.music

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearMusicProtocolTest {

    @Test
    fun paginateWearPageOverflowCursorRestartsAtZero() {
        val items = (1..10).toList()
        val (atEnd, nextAtEnd) = paginateWearPage(items, cursor = "10", pageSize = 4)
        assertEquals(listOf(1, 2, 3, 4), atEnd)
        assertEquals("4", nextAtEnd)

        val (pastEnd, nextPastEnd) = paginateWearPage(items, cursor = "999", pageSize = 4)
        assertEquals(listOf(1, 2, 3, 4), pastEnd)
        assertEquals("4", nextPastEnd)
    }

    @Test
    fun paginateWearPageNegativeAndMalformedCursorRestartAtZero() {
        val items = (1..5).toList()
        assertEquals(listOf(1, 2, 3) to "3", paginateWearPage(items, "-5", pageSize = 3))
        assertEquals(listOf(1, 2, 3) to "3", paginateWearPage(items, "abc", pageSize = 3))
        assertEquals(emptyList<Int>() to "", paginateWearPage(emptyList(), "0", pageSize = 3))
    }

    @Test
    fun paginateWearPageCoercesNonPositivePageSizeToOne() {
        val items = listOf("a", "b", "c")
        assertEquals(listOf("a") to "1", paginateWearPage(items, "", pageSize = 0))
        assertEquals(listOf("b") to "2", paginateWearPage(items, "1", pageSize = -10))
    }

    @Test
    fun effectiveWearPageCursorReturnsEmptyForFirstPageAndOverflow() {
        assertEquals("", effectiveWearPageCursor(totalCount = 10, cursor = ""))
        assertEquals("", effectiveWearPageCursor(totalCount = 10, cursor = "0"))
        assertEquals("", effectiveWearPageCursor(totalCount = 10, cursor = "-1"))
        assertEquals("", effectiveWearPageCursor(totalCount = 10, cursor = "10"))
        assertEquals("", effectiveWearPageCursor(totalCount = 10, cursor = "99"))
        assertEquals("", effectiveWearPageCursor(totalCount = 10, cursor = "bad"))
        assertEquals("5", effectiveWearPageCursor(totalCount = 10, cursor = "5"))
    }

    @Test
    fun additiveFieldsPreserveBackwardCompatibleJsonAndRoundTrip() {
        val defaultPage = WearPageSnapshot(page = WearPageId(WearPageKey.HOME), generation = 1L)
        val defaultJson = WearMusicProtocol.json.encodeToString(defaultPage)
        assertFalse(defaultJson.contains("\"cursor\""))

        val paged = defaultPage.copy(cursor = "30", nextCursor = "60", totalCount = 90)
        val pagedJson = WearMusicProtocol.json.encodeToString(paged)
        assertTrue(pagedJson.contains("\"cursor\":\"30\""))
        assertEquals(paged, WearMusicProtocol.json.decodeFromString<WearPageSnapshot>(pagedJson))

        val legacyPageJson = """{"page":{"key":"HOME"},"generation":7,"tracks":[],"totalCount":0}"""
        val decodedLegacyPage = WearMusicProtocol.json.decodeFromString<WearPageSnapshot>(legacyPageJson)
        assertEquals("", decodedLegacyPage.cursor)

        val playback = WearPlaybackState(trackId = 9L, title = "Song", positionUpdatedAtMs = 1_700_000_000_000L)
        val playbackJson = WearMusicProtocol.json.encodeToString(playback)
        assertEquals(playback, WearMusicProtocol.json.decodeFromString<WearPlaybackState>(playbackJson))

        val op = WearMusicOp(
            kind = WearOpKind.PLAY_TRACKS,
            trackIds = listOf(1L, 2L),
            sourceId = "album_7",
            sourceName = "Northbound",
            opId = "op-fixed-1",
        )
        val opJson = WearMusicProtocol.json.encodeToString(op)
        assertEquals(op, WearMusicProtocol.json.decodeFromString<WearMusicOp>(opJson))
    }
}
