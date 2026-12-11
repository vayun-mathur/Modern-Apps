package com.vayunmathur.games.arrows.platform

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.arrows.domain.ArrowsRules
import com.vayunmathur.testsupport.awaitWithMainIdle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ArrowsRapidTapTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val vmStore = ViewModelStore()

    @BeforeTest
    fun setUp() {
        synchronized(Companion) {
            if (!mainInstalled) {
                Dispatchers.setMain(Dispatchers.Unconfined)
                mainInstalled = true
            }
        }
    }

    @AfterTest
    fun tearDown() {
        vmStore.clear()
    }

    private companion object {
        var mainInstalled = false
    }

    @Test
    fun togglingShowRoutesAndRapidTapsDoNotReloadOrLoseProgress() {
        val vm = ArrowsViewModel(app).also { vmStore.put("vm", it) }
        awaitWithMainIdle("board loads") { vm.uiState.value.game != null && !vm.uiState.value.generating }
        vm.restartLevel()
        awaitWithMainIdle("fresh board") {
            vm.uiState.value.game
                ?.removed
                ?.isEmpty() == true
        }

        val puzzleBefore = requireNotNull(vm.uiState.value.game).puzzle
        vm.setShowRoutes(false)
        awaitWithMainIdle("showRoutes off") { !vm.uiState.value.showRoutes }
        assertFalse(vm.uiState.value.generating)
        assertEquals(puzzleBefore, requireNotNull(vm.uiState.value.game).puzzle)
        vm.setShowRoutes(true)
        awaitWithMainIdle("showRoutes on") { vm.uiState.value.showRoutes }

        // Fire two clearable taps back-to-back without waiting for the first store write.
        val first = ArrowsRules.clearableNow(requireNotNull(vm.uiState.value.game)).first()
        vm.tapArrow(first.id)
        val second = ArrowsRules.clearableNow(requireNotNull(vm.uiState.value.game)).firstOrNull()
        if (second != null) {
            vm.tapArrow(second.id)
            val expected = setOf(first.id, second.id)
            awaitWithMainIdle("both taps persisted") {
                runBlocking { vm.dataStore.removedArrows.first() } == expected
            }
            val currentRemoved = requireNotNull(vm.uiState.value.game).removed
            assertTrue(expected.all { it in currentRemoved })
        }

        vm.restartLevel()
        awaitWithMainIdle("clean up") { runBlocking { vm.dataStore.removedArrows.first() }.isEmpty() }
    }
}
