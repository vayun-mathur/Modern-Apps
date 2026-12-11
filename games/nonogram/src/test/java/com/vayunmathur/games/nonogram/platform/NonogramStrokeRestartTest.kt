package com.vayunmathur.games.nonogram.platform

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.games.nonogram.data.MarkMode
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class NonogramStrokeRestartTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val vmStore = ViewModelStore()

    @BeforeTest
    fun setUp() {
        runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
    }

    @AfterTest
    fun tearDown() {
        vmStore.clear()
    }

    private fun pumpUntil(
        desc: String,
        cond: () -> Boolean,
    ) {
        for (step in 0 until 2_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (step % 20 == 19) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(100L, TimeUnit.MILLISECONDS)
            }
            if (cond()) return
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(25L))
        }
        assertTrue(cond(), "timed out waiting for $desc")
    }

    @Test
    fun restartClearsInProgressStrokeAndMarkModeToggleDoesNotReloadBoard() {
        val vm = NonogramViewModel(app).also { vmStore.put("vm", it) }
        pumpUntil("board loaded") { vm.uiState.value.game != null && !vm.uiState.value.generating }

        val puzzleBefore =
            vm.uiState.value.game!!
                .puzzle
        vm.setMarkMode(MarkMode.CROSS)
        assertFalse(vm.uiState.value.generating, "toggling markMode must not flash generating")
        assertEquals(
            puzzleBefore,
            vm.uiState.value.game!!
                .puzzle,
        )

        // Start a stroke, then restart mid-stroke: extending/ending must not paint onto the fresh board.
        vm.beginStroke(0, alternate = false)
        vm.restartLevel()
        vm.extendStroke(1)
        vm.endStroke()

        val after = vm.uiState.value.game!!
        assertTrue(after.crossed.isEmpty(), "restarted board must stay clean after stale stroke extend")
        assertTrue(after.filled.isEmpty())
    }
}
