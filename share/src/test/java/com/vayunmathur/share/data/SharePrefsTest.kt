package com.vayunmathur.share.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SharePrefsTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `receive enabled defaults to false and persists round trip`() =
        runBlocking {
            assertFalse(SharePrefs.isReceiveEnabled(app))
            SharePrefs.setReceiveEnabled(app, true)
            assertTrue(SharePrefs.isReceiveEnabled(app))
            SharePrefs.setReceiveEnabled(app, false)
            assertFalse(SharePrefs.isReceiveEnabled(app))
        }
}
