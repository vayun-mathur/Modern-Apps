package com.vayunmathur.appstore.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Watch Faces source: first-party defaults, repo descriptor, and the
 * connected-watch gate. Pure — no Android needed here.
 */
class WatchFacesTest {
    @Test
    fun `source is a toggleable first-party repo on by default`() {
        assertTrue(AppSource.WATCH_FACES in AppSource.DEFAULT_ENABLED)
        assertTrue(AppSource.WATCH_FACES in AppSource.TOGGLEABLE)
        assertTrue(AppSource.WATCH_FACES in AppSource.PRIORITY)
        assertEquals(AppSource.WATCH_FACES, DefaultRepos.WATCH_FACES.source)
        assertTrue(DefaultRepos.WATCH_FACES in DefaultRepos.ALL)
        // Same signing key as the other first-party repos, so the same pin.
        assertEquals(
            DefaultRepos.MODERN_APPS.pinnedFingerprint,
            DefaultRepos.WATCH_FACES.pinnedFingerprint,
        )
        assertEquals("https://static.maproj.org/watchfaces/repo", DefaultRepos.WATCH_FACES.url)
    }

    @Test
    fun `listings show only while a watch is connected and the source is on`() {
        assertTrue(WatchFaces.visible(AppSource.DEFAULT_ENABLED, watchConnected = true))
        assertFalse(WatchFaces.visible(AppSource.DEFAULT_ENABLED, watchConnected = false))
        assertFalse(
            WatchFaces.visible(
                AppSource.DEFAULT_ENABLED - AppSource.WATCH_FACES,
                watchConnected = true,
            ),
        )
        assertFalse(WatchFaces.visible(emptySet(), watchConnected = false))
    }
}
