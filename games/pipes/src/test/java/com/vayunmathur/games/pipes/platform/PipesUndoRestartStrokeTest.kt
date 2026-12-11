package com.vayunmathur.games.pipes.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.pipes.data.LevelPack
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class PipesUndoRestartStrokeTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun undoAndRestartClearPreDrawStateAndLeftStart() {
        LevelPack.init(app)
        val vm = PipesViewModel(app)
        vm.loadLevel(0, 0)
        val level = vm.uiState.value.levelData!!
        val ep = level.endpoints.first()
        val start = ep.cells.first()
        val neighbor =
            level.adjacency[start]!!.first { n ->
                level.endpoints.none { it.colorIndex != ep.colorIndex && n in it.cells }
            }

        // Commit one real move so history is non-empty.
        vm.startDraw(start)
        vm.extendPath(neighbor)
        vm.commitDraw()
        assertTrue(
            vm.uiState.value.history
                .isNotEmpty(),
        )

        // Start a second stroke (leaving leftStart = true and preDrawState != null), then undo.
        vm.startDraw(start)
        vm.extendPath(neighbor)
        assertTrue(vm.uiState.value.leftStart)
        vm.onUndo()
        assertNull(vm.uiState.value.preDrawState)
        assertFalse(vm.uiState.value.leftStart)
        assertNull(vm.uiState.value.activeColor)

        // Commit again, open a stroke, then restart.
        vm.startDraw(start)
        vm.extendPath(neighbor)
        vm.commitDraw()
        vm.startDraw(start)
        vm.extendPath(neighbor)
        vm.onRestart()
        assertNull(vm.uiState.value.preDrawState)
        assertFalse(vm.uiState.value.leftStart)
        assertNull(vm.uiState.value.activeColor)
        assertTrue(
            vm.uiState.value.gameState.paths
                .isEmpty(),
        )
    }
}
