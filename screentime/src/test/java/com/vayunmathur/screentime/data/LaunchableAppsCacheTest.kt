package com.vayunmathur.screentime.data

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
        val entries = listOf("com.alpha.app" to "Alpha", "com.beta.app" to "Beta")
        LaunchableAppsCache.write(app, entries, localeTag = "en-US", changedPackagesSeq = 7)
        val snapshot = LaunchableAppsCache.read(app)
        assertEquals("en-US", snapshot?.localeTag)
        assertEquals(7, snapshot?.changedPackagesSeq)
        assertEquals(entries, snapshot?.apps?.map { it.packageName to it.label })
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
