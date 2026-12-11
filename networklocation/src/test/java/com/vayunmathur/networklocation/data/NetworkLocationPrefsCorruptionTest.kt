package com.vayunmathur.networklocation.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class NetworkLocationPrefsCorruptionTest {
    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `corrupt datastore file recovers cleanly without crashing`() =
        runBlocking {
            val dsFile = File(app.filesDir, "datastore_default.preferences_pb")
            dsFile.parentFile?.mkdirs()
            dsFile.writeBytes(byteArrayOf(0xFF.toByte(), 0x00, 0x01, 0x02, 0x7F))

            val prefs = NetworkLocationPrefs.getInstance(app)
            val progress = withTimeoutOrNull(300L) { prefs.progressFlow("geocoder.db").firstOrNull() }
            val speed = withTimeoutOrNull(300L) { prefs.speedMbpsFlow("geocoder.db").firstOrNull() }

            // Empty preferences after corruption handler recovery emit no key, so UI defaults to 0.0.
            assertEquals(null, progress)
            assertEquals(null, speed)
        }

    @Test
    fun `metric sanitizers clamp out-of-range and non-finite values to documented defaults`() {
        assertEquals(0.0, NetworkLocationPrefs.sanitizeProgress(Double.NaN))
        assertEquals(0.0, NetworkLocationPrefs.sanitizeProgress(Double.POSITIVE_INFINITY))
        assertEquals(0.0, NetworkLocationPrefs.sanitizeProgress(-0.5))
        assertEquals(0.5, NetworkLocationPrefs.sanitizeProgress(0.5))
        assertEquals(1.0, NetworkLocationPrefs.sanitizeProgress(2.5))

        assertEquals(0.0, NetworkLocationPrefs.sanitizeSpeed(Double.NaN))
        assertEquals(0.0, NetworkLocationPrefs.sanitizeSpeed(Double.NEGATIVE_INFINITY))
        assertEquals(0.0, NetworkLocationPrefs.sanitizeSpeed(-10.0))
        assertEquals(12.5, NetworkLocationPrefs.sanitizeSpeed(12.5))
    }
}
