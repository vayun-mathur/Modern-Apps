package com.vayunmathur.updater.platform

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class UpdaterPrefsCorruptionTest {
    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        TestSysProps.reset()
    }

    @Test
    fun `corrupt datastore file recovers to documented updater defaults`() {
        TestSysProps.setRunningBuild(dateUtcSeconds = 1000L)
        val dsFile = File(app.filesDir, "datastore_default.preferences_pb")
        dsFile.parentFile?.mkdirs()
        dsFile.writeBytes(byteArrayOf(0xFF.toByte(), 0x00, 0x01, 0x02, 0x7F))

        val vm = UpdaterViewModel(app)
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (vm.hasLoaded.value) return@repeat
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(vm.hasLoaded.value)
        assertEquals("2026090500", vm.state.currentBuild)
        assertTrue(vm.state.autoInstall)
        assertFalse(vm.state.meteredAllowed)
        assertEquals(0L, vm.state.lastCheckedMillis)
        assertNull(vm.state.available)
    }
}
