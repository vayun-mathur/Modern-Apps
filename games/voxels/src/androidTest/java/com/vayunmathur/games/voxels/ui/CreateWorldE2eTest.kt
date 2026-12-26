package com.vayunmathur.games.voxels.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.games.voxels.data.WorldManager
import com.vayunmathur.games.voxels.data.WorldMode
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CANCEL_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATE_FORM_TITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATE_PLAY_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATIVE_HINT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATIVE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.DEFAULT_WORLD_NAME
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.GAME_MODE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.MENU_SUBTITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.NO_WORLDS_TEXT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SEED_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SEED_SUPPORTING
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SURVIVAL_HINT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SURVIVAL_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.WORLD_NAME_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertOnPackage
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertWorldCountOnDisk
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.isControlSelected
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.launchMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.openCreateWorldForm
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.quitGameToMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.resetAppState
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.sortedEditTexts
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.targetContext
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitGoneText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitTextContains
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for `Route.CreateWorld` (`WorldCreatorScreen`):
 * default field/mode state, Creative <-> Survival mode switching, Cancel and
 * Back discard, whitespace-only name fallback to "New World", numeric seed,
 * and deterministic text-seed hashing with Survival persistence.
 */
@RunWith(AndroidJUnit4::class)
class CreateWorldE2eTest {
    @Before
    fun setUp() {
        resetAppState()
    }

    @After
    fun tearDown() {
        resetAppState()
    }

    @Test
    fun createForm_modeSelectionAndCancel_discardsDraftWithoutCreatingWorld() {
        val device = launchMenu()
        openCreateWorldForm(device)

        waitText(device, CREATE_FORM_TITLE)
        waitText(device, WORLD_NAME_LABEL)
        waitText(device, SEED_LABEL)
        waitText(device, SEED_SUPPORTING)
        waitText(device, GAME_MODE_LABEL)

        // Creative is preselected on arrival.
        val creativeBtn = waitText(device, CREATIVE_LABEL)
        val survivalBtn = waitText(device, SURVIVAL_LABEL)
        assertTrue("Creative should be preselected", isControlSelected(creativeBtn))
        assertFalse("Survival should not be preselected", isControlSelected(survivalBtn))
        waitText(device, CREATIVE_HINT)

        // Switch to Survival and verify hint + selection swap.
        clickText(device, SURVIVAL_LABEL)
        waitText(device, SURVIVAL_HINT)
        assertTrue("Creative hint should disappear after selecting Survival", waitGoneText(device, CREATIVE_HINT))
        assertTrue("Survival should be selected after click", isControlSelected(waitText(device, SURVIVAL_LABEL)))

        // Switch back to Creative and verify hint restores.
        clickText(device, CREATIVE_LABEL)
        waitText(device, CREATIVE_HINT)
        assertTrue("Creative should be selected again", isControlSelected(waitText(device, CREATIVE_LABEL)))

        // Populate fields, then Cancel: no world may be persisted.
        val fields = sortedEditTexts(device)
        assertTrue("expected both World name and Seed fields", fields.size >= 2)
        fields[0].setText(ABANDONED_WORLD_NAME)
        fields[1].setText(ABANDONED_SEED_TEXT)

        clickText(device, CANCEL_LABEL)
        waitText(device, MENU_SUBTITLE)
        waitText(device, NO_WORLDS_TEXT)
        assertWorldCountOnDisk(0)
        assertOnPackage(device)
    }

    @Test
    fun createForm_hardwareBack_discardsDraftAndReturnsToMenu() {
        val device = launchMenu()
        openCreateWorldForm(device)

        val fields = sortedEditTexts(device)
        assertTrue("expected at least one EditText on Create World", fields.isNotEmpty())
        fields[0].setText(BACK_DRAFT_NAME)
        clickText(device, SURVIVAL_LABEL)
        waitText(device, SURVIVAL_HINT)

        device.pressBack()
        waitText(device, MENU_SUBTITLE)
        waitText(device, NO_WORLDS_TEXT)
        assertWorldCountOnDisk(0)
        assertOnPackage(device)
    }

    @Test
    fun createWorld_blankNameWithNumericSeed_usesDefaultNameAndCreativeMode() {
        val device = launchMenu()
        openCreateWorldForm(device)

        val fields = sortedEditTexts(device)
        assertTrue("expected both World name and Seed fields", fields.size >= 2)
        fields[0].setText("   ")
        fields[1].setText(NUMERIC_SEED_TEXT)

        clickText(device, CREATE_PLAY_BUTTON)
        assertTrue("menu did not close after Create & Play", waitGoneText(device, MENU_SUBTITLE))
        assertOnPackage(device)

        quitGameToMenu(device)
        waitText(device, DEFAULT_WORLD_NAME)
        waitTextContains(device, "Seed: $NUMERIC_SEED_VALUE")

        val saved = WorldManager.listWorlds(targetContext()).firstOrNull { it.meta.name == DEFAULT_WORLD_NAME }
        assertNotNull("default-named world not persisted on disk", saved)
        assertEquals(NUMERIC_SEED_VALUE, saved!!.meta.seed)
        assertEquals(WorldMode.CREATIVE, saved.meta.mode)
        assertOnPackage(device)
    }

    @Test
    fun createWorld_textSeedWithSurvivalMode_hashesSeedAndPersistsMode() {
        val device = launchMenu()
        openCreateWorldForm(device)

        val fields = sortedEditTexts(device)
        assertTrue("expected both World name and Seed fields", fields.size >= 2)
        fields[0].setText(TEXT_SEED_WORLD_NAME)
        fields[1].setText(TEXT_SEED_INPUT)

        clickText(device, SURVIVAL_LABEL)
        waitText(device, SURVIVAL_HINT)

        clickText(device, CREATE_PLAY_BUTTON)
        assertTrue("menu did not close after Create & Play", waitGoneText(device, MENU_SUBTITLE))
        assertOnPackage(device)

        quitGameToMenu(device)
        val expectedSeed = WorldManager.resolveSeed(TEXT_SEED_INPUT)
        waitText(device, TEXT_SEED_WORLD_NAME)
        waitTextContains(device, "Seed: $expectedSeed")

        val saved = WorldManager.listWorlds(targetContext()).firstOrNull { it.meta.name == TEXT_SEED_WORLD_NAME }
        assertNotNull("text-seed Survival world not persisted on disk", saved)
        assertEquals(expectedSeed, saved!!.meta.seed)
        assertEquals(WorldMode.SURVIVAL, saved.meta.mode)
        assertOnPackage(device)
    }

    private companion object {
        private const val ABANDONED_WORLD_NAME = "Draft Abandoned"
        private const val ABANDONED_SEED_TEXT = "999"
        private const val BACK_DRAFT_NAME = "Back Discarded"
        private const val NUMERIC_SEED_TEXT = "4242"
        private const val NUMERIC_SEED_VALUE = 4242
        private const val TEXT_SEED_WORLD_NAME = "Mesa Outpost"
        private const val TEXT_SEED_INPUT = "MesaSeed"
    }
}
