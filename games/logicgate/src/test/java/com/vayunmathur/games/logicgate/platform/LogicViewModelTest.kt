package com.vayunmathur.games.logicgate.platform

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.logicgate.domain.model.Chips
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LogicViewModelTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @AfterTest fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun await(
        desc: String,
        cond: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(25)
        }
        assertTrue(cond(), "timed out: $desc")
    }

    @Test fun `progression loads all levels with first unlocked`() {
        val vm = LogicViewModel(app, compute = Dispatchers.Unconfined, io = Dispatchers.Unconfined)
        await("progression") {
            vm.progression.value.levels
                .isNotEmpty()
        }
        val levels = vm.progression.value.levels
        assertEquals(28, levels.size)
        assertTrue(levels.first().unlocked)
        assertEquals(0, vm.progression.value.solved)
        assertTrue(
            vm.sandbox.value.components
                .isEmpty(),
        )
        assertNotNull(vm.achievementsManager.value)
        vm.dismissAchievement()
    }

    @Test fun `open level loads editor state and reopening same level is ignored`() {
        val vm = LogicViewModel(app, compute = Dispatchers.Unconfined, io = Dispatchers.Unconfined)
        await("progression") {
            vm.progression.value.levels
                .isNotEmpty()
        }
        vm.openLevel("does-not-exist")
        assertNull(vm.game.value)
        vm.openLevel("not")
        await("level open") {
            vm.game.value
                ?.level
                ?.id == "not"
        }
        val first = vm.game.value!!
        assertEquals("and", first.nextLevelId)
        assertTrue(first.chips.isNotEmpty())
        vm.openLevel("not") // same level and unchanged catalog: no-op
        assertTrue(vm.game.value === first || vm.game.value?.fitToken == first.fitToken)
        // Creating a component changes the catalog, so reopening the same level refreshes its tray.
        val customId = vm.createComponent("Helper", "")
        vm.openLevel("not")
        await("not reloaded with new component") {
            vm.game.value
                ?.chips
                ?.any { it.id == customId } == true
        }
        vm.deleteComponent(customId)
        vm.openLevel("and")
        await("and open") {
            vm.game.value
                ?.level
                ?.id == "and"
        }
    }

    @Test fun `component create open rename via editor and delete`() {
        val vm = LogicViewModel(app, compute = Dispatchers.Unconfined, io = Dispatchers.Unconfined)
        await("progression") {
            vm.progression.value.levels
                .isNotEmpty()
        }
        val id = vm.createComponent("  My Gate ", "")
        assertTrue(id.startsWith("custom:"))
        assertEquals(1, vm.sandbox.value.components.size)
        assertEquals(
            "My Gate",
            vm.sandbox.value.components
                .first()
                .name,
        )
        vm.openComponent(id)
        assertEquals(
            id,
            vm.game.value
                ?.sandbox
                ?.id,
        )
        vm.openComponent("custom:missing")
        assertEquals(
            id,
            vm.game.value
                ?.sandbox
                ?.id,
        )
        vm.deleteComponent(id)
        assertTrue(
            vm.sandbox.value.components
                .isEmpty(),
        )
        assertNull(vm.game.value)
        vm.deleteComponent(id) // already gone: no crash
    }

    @Test fun `contract derived state helpers`() {
        val card =
            LevelCard(
                "not",
                1,
                0,
                com.vayunmathur.games.logicgate.domain.levels.Chapter.BASICS,
                unlocked = true,
                stars = 0,
                bestCost = null,
                par = 1,
            )
        assertEquals(false, card.completed)
        assertEquals(true, card.copy(bestCost = 1).completed)
        val sandbox =
            SandboxUiState(
                listOf(
                    ComponentCard("b", "beta", "zeta", 1, 1, 2),
                    ComponentCard("a", "alpha", "Alpha", 2, 1, null),
                ),
            )
        assertEquals(listOf("Alpha", "zeta"), sandbox.groups.map { it.first })
        assertNull(
            sandbox.groups
                .first()
                .second
                .first()
                .cost,
        )
    }

    @Test fun `sandbox groups differing only by case keep every component`() {
        val first = ComponentCard("a", "alpha", "Adders", 1, 1, 1)
        val second = ComponentCard("b", "beta", "adders", 1, 1, 1)
        val groups = SandboxUiState(listOf(first, second)).groups
        assertEquals(
            listOf(first, second),
            groups.single().second,
            "two groups that differ only by case must merge, not let one " +
                "silently replace the other in the sandbox list",
        )
    }

    @Test fun `saved state handle restores editor ui state after process death`() {
        val handle = SavedStateHandle()
        val firstVm =
            LogicViewModel(
                app,
                savedStateHandle = handle,
                compute = Dispatchers.Unconfined,
                io = Dispatchers.Unconfined,
            )
        await("progression") {
            firstVm.progression.value.levels
                .isNotEmpty()
        }
        firstVm.openLevel("not")
        await("level open") {
            firstVm.game.value
                ?.level
                ?.id == "not"
        }
        val nand =
            requireNotNull(
                firstVm.game.value
                    ?.chips
                    ?.firstOrNull { it.id == Chips.NAND },
            )
        firstVm.editor.setInput(0, 1)
        firstVm.editor.probe(1)
        firstVm.editor.showBrief(true)
        firstVm.editor.showChipInfo(nand)

        // Recreate the ViewModel with the same SavedStateHandle to simulate process death.
        val restoredVm =
            LogicViewModel(
                app,
                savedStateHandle = handle,
                compute = Dispatchers.Unconfined,
                io = Dispatchers.Unconfined,
            )
        await("restored progression") {
            restoredVm.progression.value.levels
                .isNotEmpty()
        }
        restoredVm.openLevel("not")
        await("restored level") {
            restoredVm.game.value
                ?.level
                ?.id == "not"
        }
        val restored = requireNotNull(restoredVm.game.value)
        assertEquals(listOf(1), restored.manualInputs)
        assertEquals(1, restored.probeCase)
        assertEquals(true, restored.showBrief)
        assertEquals(Chips.NAND, restored.infoChip?.id)
    }
}
