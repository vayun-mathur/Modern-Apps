package com.vayunmathur.launcher.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WearPackageMonitorTest {

    @Test
    fun `aborted install is cleared on package removed and label resolves only once`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        var labelLookups = 0
        val monitor = WearPackageMonitor(
            context = ctx,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            labelResolver = { pkg ->
                labelLookups++
                "Resolved $pkg"
            },
        )

        // First progress tick inserts promise and resolves label once.
        monitor.handleLoadingProgressChanged("com.example.pending", 0.25f)
        assertEquals(1, labelLookups)
        assertEquals(1, monitor.installing.value.size)
        assertEquals("Resolved com.example.pending", monitor.installing.value.single().label)
        assertEquals(0.25f, monitor.installing.value.single().progress)

        // Subsequent progress ticks update progress WITHOUT resolving label again.
        monitor.handleLoadingProgressChanged("com.example.pending", 0.50f)
        monitor.handleLoadingProgressChanged("com.example.pending", 0.80f)
        assertEquals(1, labelLookups)
        assertEquals(0.80f, monitor.installing.value.single().progress)

        // Aborted install fires onPackageRemoved -> promise must be removed and tick bumped.
        val tickBefore = monitor.changeTick.value
        monitor.handlePackageRemoved("com.example.pending")
        assertTrue(monitor.installing.value.isEmpty(), "aborted promise must be cleared onPackageRemoved")
        assertEquals(tickBefore + 1, monitor.changeTick.value)
    }

    @Test
    fun `completion progress clears promise`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val monitor = WearPackageMonitor(
            context = ctx,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            labelResolver = { "Demo" },
        )
        monitor.handleLoadingProgressChanged("com.example.demo", 0.4f)
        assertEquals(1, monitor.installing.value.size)
        monitor.handleLoadingProgressChanged("com.example.demo", 1.0f)
        assertTrue(monitor.installing.value.isEmpty())
    }
}
