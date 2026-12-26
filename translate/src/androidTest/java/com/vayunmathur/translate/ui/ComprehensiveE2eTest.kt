package com.vayunmathur.translate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.translate.domain.Languages
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive language picker, recents, persistence, and language swap E2E
 * tests.
 *
 * Uses `By.desc("Swap languages")` to anchor the language bar (no hardcoded pixel
 * heights) and matches `LanguagePickerScreen`'s actual `CommonSearchBar` chrome
 * (no stale `"Source language"` title assumption).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private lateinit var harness: TranslateE2eHarness

    @Before
    fun setUp() {
        harness = TranslateE2eHarness()
        harness.grantAllPermissions()
        harness.prepareGatePass()
        harness.resetLanguages(source = Languages.AUTO.code, target = TranslateE2eHarness.DEFAULT_TARGET_CODE)
    }

    @After
    fun tearDown() {
        harness.resetLanguages()
        harness.cleanup()
    }

    @Test
    fun sourceAndTargetPickers_searchEmptyBackRecentsAndSelection() {
        harness.launchMain()
        harness.awaitTextScreen()
        harness.assertLanguageBarBecomes(AUTO_NAME, SPANISH_NAME)

        // Source picker includes pinned Auto row and All languages header.
        harness.openLanguagePicker(forSource = true)
        assertNotNull(
            "pinned Auto row missing in source picker",
            harness.waitNodeWithLine(TranslateE2eHarness.AUTO_DETECT_SUBTITLE),
        )
        assertNotNull(
            "All languages section header missing",
            harness.waitNodeWithLine(TranslateE2eHarness.ALL_LANGUAGES),
        )

        // Search filters by English name and clears via the trailing Close icon.
        harness.typeInPickerSearch(FRENCH.englishName)
        assertNotNull(
            "French native name missing after searching French",
            harness.waitNodeWithLine(FRENCH.nativeName),
        )
        assertTrue(
            "unrelated language Afrikaans remained visible after filtering for French",
            harness.waitGoneLine(AFRIKAANS.nativeName),
        )
        val clearSearch =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_CLOSE)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("search clear button missing when query is non-empty", clearSearch)
        harness.clickCenter(clearSearch)
        assertNotNull(
            "Auto row did not reappear after clearing picker search",
            harness.waitNodeWithLine(TranslateE2eHarness.AUTO_DETECT_SUBTITLE),
        )

        // Empty search query shows the exact localized empty-match state.
        harness.typeInPickerSearch(NO_MATCH_QUERY)
        assertNotNull(
            "empty search state message missing",
            harness.waitNodeWithLine("No languages match \u201C$NO_MATCH_QUERY\u201D"),
        )

        // Navigating back from picker preserves the existing selection.
        val backBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_BACK)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Back button missing on language picker", backBtn)
        harness.clickCenter(backBtn)
        harness.awaitTextScreen()
        harness.assertLanguageBarBecomes(AUTO_NAME, SPANISH_NAME)

        // Selecting a concrete source updates the language bar and records a recent.
        harness.openLanguagePicker(forSource = true)
        harness.selectLanguageInPicker(ENGLISH)
        harness.assertLanguageBarBecomes(ENGLISH_NAME, SPANISH_NAME)

        harness.openLanguagePicker(forSource = true)
        assertNotNull(
            "Recent languages section did not appear after selecting English",
            harness.waitNodeWithLine(TranslateE2eHarness.RECENT_LANGUAGES),
        )
        assertNotNull(
            "English missing under Recent languages",
            harness.waitNodeWithLine(ENGLISH_NAME),
        )
        harness.device.pressBack()
        harness.awaitTextScreen()

        // Target picker excludes Auto and records selected target in recents.
        harness.openLanguagePicker(forSource = false)
        assertNull(
            "Auto row must not appear in target language picker",
            harness.findNodeWithLine(TranslateE2eHarness.AUTO_DETECT_SUBTITLE),
        )
        harness.selectLanguageInPicker(GERMAN)
        harness.assertLanguageBarBecomes(ENGLISH_NAME, GERMAN_NAME)

        harness.openLanguagePicker(forSource = false)
        assertNotNull(
            "Recent languages section did not appear in target picker",
            harness.waitNodeWithLine(TranslateE2eHarness.RECENT_LANGUAGES),
        )
        harness.device.pressBack()
        harness.awaitTextScreen()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun languageSelection_persistsAcrossRelaunch() {
        harness.launchMain()
        harness.awaitTextScreen()

        harness.openLanguagePicker(forSource = true)
        harness.selectLanguageInPicker(ENGLISH)
        harness.openLanguagePicker(forSource = false)
        harness.selectLanguageInPicker(GERMAN)
        harness.assertLanguageBarBecomes(ENGLISH_NAME, GERMAN_NAME)

        // Relaunch with a fresh Activity/ViewModel and verify DataStore persisted the pair.
        harness.launchMain()
        harness.awaitTextScreen()
        harness.assertLanguageBarBecomes(ENGLISH_NAME, GERMAN_NAME)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun swapLanguages_disabledForAuto_exchangesConcretePair() {
        harness.launchMain()
        harness.awaitTextScreen()
        harness.assertLanguageBarBecomes(AUTO_NAME, SPANISH_NAME)

        // Swap is disabled when source is Auto; tapping it must not alter the pair.
        val swapWhileAuto = harness.swapButton()
        assertFalse("swap button must be disabled when source is Auto", swapWhileAuto.isEnabled)
        harness.clickCenter(swapWhileAuto)
        harness.assertLanguageBarBecomes(AUTO_NAME, SPANISH_NAME)

        // Pick a concrete source so swap becomes enabled and exchanges both sides.
        harness.openLanguagePicker(forSource = true)
        harness.selectLanguageInPicker(ENGLISH)
        harness.assertLanguageBarBecomes(ENGLISH_NAME, SPANISH_NAME)

        val swapEnabled = harness.swapButton()
        assertTrue("swap button must be enabled for concrete source", swapEnabled.isEnabled)
        harness.clickCenter(swapEnabled)
        harness.assertLanguageBarBecomes(SPANISH_NAME, ENGLISH_NAME)

        // Swapping a second time restores the original pair.
        harness.clickCenter(harness.swapButton())
        harness.assertLanguageBarBecomes(ENGLISH_NAME, SPANISH_NAME)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private val ENGLISH = Languages.byCode("en")
        private val SPANISH = Languages.byCode("es")
        private val FRENCH = Languages.byCode("fr")
        private val GERMAN = Languages.byCode("de")
        private val AFRIKAANS = Languages.byCode("af")

        private val AUTO_NAME = Languages.AUTO.nativeName
        private val ENGLISH_NAME = ENGLISH.nativeName
        private val SPANISH_NAME = SPANISH.nativeName
        private val GERMAN_NAME = GERMAN.nativeName

        private const val NO_MATCH_QUERY = "zzznosuchlang"
    }
}
