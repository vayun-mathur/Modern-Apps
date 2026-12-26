package com.vayunmathur.translate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.translate.data.TranslateRepository
import com.vayunmathur.translate.domain.Languages
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end tests for `HistoryScreen` and `TranslateRepository` persistence:
 * empty state, deterministic seeded rows (favorites sorted first), favorite
 * toggle, individual delete, Clear non-favorites (preserving favorites),
 * persistence across relaunch, and tapping a row to reuse it on
 * `TextTranslateScreen` (including swap promoting the reused output).
 */
@RunWith(AndroidJUnit4::class)
class HistoryE2eTest {
    private lateinit var harness: TranslateE2eHarness

    @Before
    fun setUp() {
        harness = TranslateE2eHarness()
        harness.grantAllPermissions()
        harness.prepareGatePass()
        harness.clearAllHistory()
        harness.resetLanguages()
    }

    @After
    fun tearDown() {
        harness.clearAllHistory()
        harness.resetLanguages()
        harness.cleanup()
    }

    @Test
    fun emptyHistory_showsEmptyMessageAndHidesClearButton() {
        harness.launchMain()
        harness.awaitTextScreen()
        openHistoryScreen()

        assertNotNull(
            "History title missing",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.HISTORY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "empty history message missing",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.HISTORY_EMPTY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        assertNull(
            "Clear button must be hidden when history is empty",
            harness.device.findObject(By.text(TranslateE2eHarness.CLEAR_HISTORY)),
        )

        val backBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_BACK)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Back button missing on HistoryScreen", backBtn)
        harness.clickCenter(backBtn)
        harness.awaitTextScreen()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun seededHistory_favoritesFirst_toggleDeleteClearAndPersists() {
        harness.seedHistory(
            listOf(
                SEED_REGULAR_ES,
                SEED_REGULAR_FR,
                SEED_FAVORITE_ES,
            ),
        )

        harness.launchMain()
        harness.awaitTextScreen()
        openHistoryScreen()

        // All three seeded entries and their language-pair headers render.
        val favoriteNode = harness.waitNodeWithLine(SEED_FAVORITE_ES.sourceText)
        val regularEsNode = harness.waitNodeWithLine(SEED_REGULAR_ES.sourceText)
        val regularFrNode = harness.waitNodeWithLine(SEED_REGULAR_FR.sourceText)
        assertNotNull("favorited history record missing", favoriteNode)
        assertNotNull("regular Spanish history record missing", regularEsNode)
        assertNotNull("regular French history record missing", regularFrNode)
        assertNotNull("translated text missing for favorite", harness.waitNodeWithLine(SEED_FAVORITE_ES.translatedText))
        assertNotNull("language pair header missing", harness.waitNodeWithLine(PAIR_EN_FR))

        // Favorites sort above regular history records.
        assertTrue(
            "favorite record should render above non-favorite records",
            favoriteNode!!.visibleBounds.top < regularEsNode!!.visibleBounds.top &&
                favoriteNode.visibleBounds.top < regularFrNode!!.visibleBounds.top,
        )

        // Toggle favorite on the French row and verify Room persistence both ways.
        val repo = TranslateRepository.get(harness.targetContext)
        val favFrButton = harness.findActionButtonForRow(SEED_REGULAR_FR.sourceText, TranslateE2eHarness.DESC_FAVORITE)
        assertNotNull("Favorite button missing for French history row", favFrButton)
        harness.clickCenter(favFrButton!!)
        assertTrue(
            "French record did not become favorite in DB",
            harness.waitUntil(TranslateE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking {
                    repo.favorites.first().any { it.sourceText == SEED_REGULAR_FR.sourceText }
                }.takeIf { it }
            } == true,
        )
        val unfavFrButton =
            harness.waitUntil(TranslateE2eHarness.SHORT_TIMEOUT_MS) {
                harness.findActionButtonForRow(SEED_REGULAR_FR.sourceText, TranslateE2eHarness.DESC_FAVORITE)
            }
        assertNotNull("Favorite button missing for unstar", unfavFrButton)
        harness.clickCenter(unfavFrButton!!)
        assertTrue(
            "French record did not unstar in DB",
            harness.waitUntil(TranslateE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking {
                    repo.favorites.first().none { it.sourceText == SEED_REGULAR_FR.sourceText }
                }.takeIf { it }
            } == true,
        )

        // Delete an individual record via its Delete icon.
        val deleteFrButton =
            harness.waitUntil(TranslateE2eHarness.SHORT_TIMEOUT_MS) {
                harness.findActionButtonForRow(SEED_REGULAR_FR.sourceText, TranslateE2eHarness.DESC_DELETE)
            }
        assertNotNull("Delete button missing for French history row", deleteFrButton)
        harness.clickCenter(deleteFrButton!!)
        assertTrue(
            "deleted French record remained visible",
            harness.waitGoneLine(SEED_REGULAR_FR.sourceText),
        )

        // Clear removes all remaining non-favorites while keeping favorites, and hides Clear.
        val clearButton =
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.CLEAR_HISTORY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Clear button missing while non-favorite exists", clearButton)
        harness.clickCenter(clearButton)
        assertTrue(
            "non-favorite record remained after Clear",
            harness.waitGoneLine(SEED_REGULAR_ES.sourceText),
        )
        assertNotNull(
            "favorite record was wrongly deleted by Clear",
            harness.waitNodeWithLine(SEED_FAVORITE_ES.sourceText),
        )
        assertTrue(
            "Clear button must hide once only favorites remain",
            harness.waitUntil(TranslateE2eHarness.SHORT_TIMEOUT_MS) {
                if (harness.device.findObject(By.text(TranslateE2eHarness.CLEAR_HISTORY)) == null) true else null
            } == true,
        )

        // Relaunch and confirm the favorite persisted while cleared entries stayed gone.
        harness.launchMain()
        harness.awaitTextScreen()
        openHistoryScreen()
        assertNotNull(
            "favorite record did not persist across relaunch",
            harness.waitNodeWithLine(SEED_FAVORITE_ES.sourceText),
        )
        assertNull(
            "cleared non-favorite reappeared after relaunch",
            harness.findNodeWithLine(SEED_REGULAR_ES.sourceText),
        )

        // Deleting the last favorite returns HistoryScreen to its empty state.
        val deleteFavButton =
            harness.findActionButtonForRow(SEED_FAVORITE_ES.sourceText, TranslateE2eHarness.DESC_DELETE)
        assertNotNull("Delete button missing on remaining favorite", deleteFavButton)
        harness.clickCenter(deleteFavButton!!)
        assertNotNull(
            "empty state did not appear after deleting last history row",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.HISTORY_EMPTY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun tapHistoryRow_reusesRecordInTextScreen_andSwapPromotesOutput() {
        harness.seedHistory(listOf(SEED_REUSE_FR))

        harness.launchMain()
        harness.awaitTextScreen()
        openHistoryScreen()

        val rowNode = harness.waitNodeWithLine(SEED_REUSE_FR.sourceText)
        assertNotNull("seeded reuse record missing from History", rowNode)
        harness.clickCenter(rowNode!!)

        // Returns to TextTranslateScreen with reused source text and language pair.
        harness.awaitTextScreen()
        assertNotNull(
            "reused source text did not populate input field",
            harness.device.wait(
                Until.findObject(By.text(SEED_REUSE_FR.sourceText)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        harness.assertLanguageBarBecomes(ENGLISH_NAME, FRENCH_NAME)

        // Swapping promotes the reused output text into the source field and swaps the pair.
        val swapBtn = harness.swapButton()
        assertTrue("swap button must be enabled after reusing concrete pair", swapBtn.isEnabled)
        harness.clickCenter(swapBtn)
        harness.assertLanguageBarBecomes(FRENCH_NAME, ENGLISH_NAME)
        assertNotNull(
            "swapping did not promote reused translation into input field",
            harness.device.wait(
                Until.findObject(By.text(SEED_REUSE_FR.translatedText)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private fun openHistoryScreen() {
        val historyBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_HISTORY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("History toolbar button not found", historyBtn)
        harness.clickCenter(historyBtn)
        assertNotNull(
            "History screen never opened",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.HISTORY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
    }

    private companion object {
        private val ENGLISH_NAME = Languages.displayName("en")
        private val FRENCH_NAME = Languages.displayName("fr")
        private val PAIR_EN_FR = "$ENGLISH_NAME \u2192 $FRENCH_NAME"

        private val SEED_FAVORITE_ES =
            SeedRecord(
                sourceText = "Where is the train station?",
                translatedText = "\u00BFD\u00F3nde est\u00E1 la estaci\u00F3n de tren?",
                sourceLang = "en",
                targetLang = "es",
                isFavorite = true,
            )
        private val SEED_REGULAR_ES =
            SeedRecord(
                sourceText = "Good morning",
                translatedText = "Buenos d\u00EDas",
                sourceLang = "en",
                targetLang = "es",
                isFavorite = false,
            )
        private val SEED_REGULAR_FR =
            SeedRecord(
                sourceText = "Thank you very much",
                translatedText = "Merci beaucoup",
                sourceLang = "en",
                targetLang = "fr",
                isFavorite = false,
            )
        private val SEED_REUSE_FR =
            SeedRecord(
                sourceText = "Hello friend",
                translatedText = "Bonjour ami",
                sourceLang = "en",
                targetLang = "fr",
                isFavorite = false,
            )
    }
}
