package com.vayunmathur.parentalcontrols.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class LaunchableAppsCacheTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        LaunchableAppsCache.clear(app)
    }

    @Test
    fun missingCacheReturnsNull() {
        LaunchableAppsCache.clear(app)
        assertNull(LaunchableAppsCache.read(app))
    }

    @Test
    fun writeAndReadRoundTrip() {
        val entries = listOf("com.game.one" to "Game One", "com.video.two" to "Video Two")
        LaunchableAppsCache.write(app, entries)
        assertEquals(entries, LaunchableAppsCache.read(app))
    }

    @Test
    fun emptyListRoundTripsDistinctFromMissing() {
        LaunchableAppsCache.write(app, emptyList())
        assertEquals(emptyList(), LaunchableAppsCache.read(app))
    }

    @Test
    fun corruptJsonRecoversByDeletingFile() {
        val file = LaunchableAppsCache.cacheFile(app)
        file.parentFile?.mkdirs()
        file.writeText("{corrupt")
        assertNull(LaunchableAppsCache.read(app))
        assertFalse(file.exists())
    }

    @Test
    fun incompatibleVersionRecoversByDeletingFile() {
        val file = LaunchableAppsCache.cacheFile(app)
        file.parentFile?.mkdirs()
        file.writeText("""{"version":999,"apps":[]}""")
        assertNull(LaunchableAppsCache.read(app))
        assertFalse(file.exists())
    }

    @Test
    fun clearDeletesCacheFile() {
        LaunchableAppsCache.write(app, listOf("com.a" to "A"))
        assertTrue(LaunchableAppsCache.cacheFile(app).exists())
        LaunchableAppsCache.clear(app)
        assertFalse(LaunchableAppsCache.cacheFile(app).exists())
        assertNull(LaunchableAppsCache.read(app))
    }
}
