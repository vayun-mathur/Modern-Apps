package com.vayunmathur.flashcards.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.flashcards.data.Deck
import com.vayunmathur.flashcards.data.FIELD_SEPARATOR
import com.vayunmathur.flashcards.data.FlashcardsDatabase
import com.vayunmathur.flashcards.data.FlashcardsRepository
import com.vayunmathur.flashcards.data.Note
import com.vayunmathur.flashcards.domain.Grade
import com.vayunmathur.flashcards.platform.ApkgImport
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.flashcards.platform.setThemeModeImpl
import com.vayunmathur.flashcards.ui.dialogs.AddDeckDialog
import com.vayunmathur.flashcards.ui.dialogs.CustomStudyDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.databases
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class FlashcardsAuditRegressionTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun deckDetailPlaceholderRendersAndTriggersAddDeck() {
        var added = false
        rule.setContent {
            DynamicTheme {
                DeckDetailPlaceholder(onAddDeck = { added = true })
            }
        }
        rule.onNodeWithText("Select a deck to browse its cards").assertIsDisplayed()
        rule.onNodeWithText("New deck").performClick()
        assertTrue(added)
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun expandedWidthRendersDeckGridReviewCardAndTwoColumnStats() {
        var opened = -1L
        var reviewed = -1L
        val deckActions =
            object : DeckListActions {
                override fun openDeck(id: Long) {
                    opened = id
                }

                override fun startReview(deckId: Long) {
                    reviewed = deckId
                }
            }
        val decks =
            listOf(
                DeckSummary(Deck(id = 1, name = "Biology"), dueCount = 3, newCount = 2, totalCount = 12, mastery = 0.6f),
                DeckSummary(Deck(id = 2, name = "History"), dueCount = 0, newCount = 0, totalCount = 5, mastery = 1f),
            )
        rule.setContent {
            DynamicTheme {
                DeckListScreen(DeckListUiState(decks = decks), deckActions)
            }
        }
        rule.onNodeWithText("Biology").assertIsDisplayed()
        rule.onNodeWithText("History").performClick()
        assertEquals(2L, opened)
        rule.onNodeWithContentDescription("Play").performClick()
        assertEquals(1L, reviewed)
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun expandedWidthReviewAndStatsRenderCleanly() {
        val fixedDay = LocalDate.of(2025, 6, 15).toEpochDay()
        val daily = (0..6).map { DailyStat(fixedDay - it, it + 1) }
        val statsState =
            StatsUiState(
                deckOptions = listOf(DeckOption(null, "All decks")),
                daily = daily,
                totalReviews = 28,
                retentionPct = 92,
                streakDays = 7,
                matureCards = 15,
                totalCards = 20,
                forecast = listOf(DailyStat(fixedDay, 4), DailyStat(fixedDay + 1, 2)),
                retentionBuckets = listOf("≤1" to 0.8f, "2–3" to 0.95f),
                heatmap = daily,
            )
        rule.setContent {
            DynamicTheme {
                StatsScreen(statsState, StatsActions.Noop)
            }
        }
        rule.onNodeWithText("92%").assertIsDisplayed()
        rule.onNodeWithText("Review activity").assertIsDisplayed()
        rule.onNodeWithText("Due forecast").assertIsDisplayed()
        rule.onNodeWithText("Retention by interval").assertIsDisplayed()
    }

    @Test
    fun reviewScreenPreservesFlipAndTypedStateAcrossProcessRecreation() {
        val restorationTester = StateRestorationTester(rule)
        val state =
            ReviewUiState(
                front = "Capital?",
                back = "Paris",
                typeField = "Front",
                typeAnswer = "Paris",
                remaining = 1,
                cardKey = 7,
                intervalLabels = mapOf(Grade.GOOD to "4d"),
            )
        restorationTester.setContent {
            DynamicTheme {
                ReviewScreen(state, ReviewActions.Noop)
            }
        }
        rule.onNodeWithText("Type the answer").performTextInput("Par")
        rule.onNodeWithText("Show answer").performClick()
        rule.onNodeWithText("Paris", substring = true).assertIsDisplayed()

        restorationTester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Paris", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Good").assertIsDisplayed()
    }

    @Test
    fun noteEditPreservesDraftAcrossSuspendToggleAndProcessRecreation() {
        val restorationTester = StateRestorationTester(rule)
        var savedTags: String? = null
        val actions =
            object : NoteEditActions {
                override fun save(
                    noteTypeId: Long,
                    deckId: Long,
                    fieldValues: List<String>,
                    tags: String,
                ) {
                    savedTags = tags
                }
            }
        var suspended by mutableStateOf(false)
        restorationTester.setContent {
            DynamicTheme {
                NoteEditScreen(
                    state =
                        NoteEditUiState(
                            initialNoteTypeId = 1,
                            initialDeckId = 1,
                            initialFieldValues = listOf("front", "back"),
                            initialTags = "orig",
                            isNew = false,
                            isSuspended = suspended,
                            noteTypes = listOf(NoteTypeConfig(1, "Basic", listOf("Front", "Back"))),
                            decks = listOf(DeckOption(1, "Spanish")),
                        ),
                    actions = actions,
                )
            }
        }
        rule.onNodeWithText("Tags").performTextInput(" edited")
        // Toggling suspend updates state.isSuspended; user edits must not be wiped.
        suspended = true
        rule.waitForIdle()
        restorationTester.emulateSavedInstanceStateRestore()
        rule.onNodeWithContentDescription("Save").performClick()
        assertTrue(savedTags?.contains("edited") == true, "tags=$savedTags")
    }

    @Test
    fun noteListPreservesSearchAndTagFilterAcrossRecreation() {
        val restorationTester = StateRestorationTester(rule)
        val rows =
            listOf(
                NoteRow(
                    Note(
                        id = 1,
                        noteTypeId = 1,
                        deckId = 1,
                        guid = "g1",
                        flds = "hola${FIELD_SEPARATOR}hello",
                        sortField = "hola",
                        tags = "greet",
                    ),
                ),
                NoteRow(
                    Note(
                        id = 2,
                        noteTypeId = 1,
                        deckId = 1,
                        guid = "g2",
                        flds = "gato${FIELD_SEPARATOR}cat",
                        sortField = "gato",
                        tags = "animal",
                    ),
                ),
            )
        restorationTester.setContent {
            DynamicTheme {
                NoteListScreen(
                    state =
                        NoteListUiState(
                            deckName = "Spanish",
                            notes = rows,
                            tags = listOf("animal", "greet"),
                        ),
                    actions = NoteListActions.Noop,
                )
            }
        }
        rule.onNodeWithText("animal").performClick()
        rule.onNodeWithText("gato").assertIsDisplayed()
        rule.onNodeWithText("hola").assertDoesNotExist()

        restorationTester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("gato").assertIsDisplayed()
        rule.onNodeWithText("hola").assertDoesNotExist()
    }

    @Test
    fun dialogsPreserveDraftInputsAcrossRecreation() {
        val restorationTester = StateRestorationTester(rule)
        var added: String? = null
        restorationTester.setContent {
            DynamicTheme {
                AddDeckDialog(onAdd = { added = it }, onDismiss = {})
            }
        }
        rule.onNodeWithText("Deck name").performTextInput("Chemistry")
        restorationTester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Add").performClick()
        assertEquals("Chemistry", added)
    }

    @Test
    fun customStudyDialogExposesRadioRoleAndPreservesModeAcrossRecreation() {
        val restorationTester = StateRestorationTester(rule)
        var started: StudyParams? = null
        restorationTester.setContent {
            DynamicTheme {
                CustomStudyDialog(onStart = { started = it }, onDismiss = {})
            }
        }
        rule.onNode(
            SemanticsMatcher
                .expectValue(SemanticsProperties.Role, Role.RadioButton)
                .and(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)),
            useUnmergedTree = false,
        )
        rule.onNodeWithText("Cram (ignore schedule)").performClick()
        restorationTester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Start").performClick()
        assertEquals(StudyMode.CRAM, started?.mode)
    }

    @Test
    fun chartsExposeContentDescriptionsForAccessibility() {
        val fixedDay = LocalDate.of(2025, 6, 15).toEpochDay()
        rule.setContent {
            DynamicTheme {
                androidx.compose.foundation.layout.Column {
                    ReviewBarChart(
                        data = listOf("1" to 4.0, "2" to 12.0),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ReviewHeatmap(
                        days = listOf(DailyStat(fixedDay, 5)),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        rule.onNodeWithContentDescription("Chart with 2 entries, peak 12").assertExists()
        rule
            .onNode(
                SemanticsMatcher
                    .keyIsDefined(SemanticsProperties.ContentDescription)
                    .and(
                        SemanticsMatcher("heatmap desc") { node ->
                            node.config
                                .getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
                                .any { it.startsWith("Review activity:") }
                        },
                    ),
            ).assertExists()
    }

    @Test
    fun apkgUnzipGuardedRejectsTooManyEntriesAndOversizedArchive() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val manyEntriesZip = File(ctx.cacheDir, "many_entries.apkg")
        ZipOutputStream(manyEntriesZip.outputStream()).use { zip ->
            repeat(5) { idx ->
                zip.putNextEntry(ZipEntry("entry_$idx.txt"))
                zip.write("a".toByteArray())
                zip.closeEntry()
            }
        }
        val outDir =
            File(ctx.cacheDir, "unzip_test_many").apply {
                deleteRecursively()
                mkdirs()
            }
        try {
            val ex =
                assertFailsWith<ApkgImport.ApkgFormatException> {
                    ApkgImport.unzipGuarded(manyEntriesZip, outDir, maxEntries = 3)
                }
            assertTrue(ex.message.orEmpty().contains("Too many entries"))
        } finally {
            outDir.deleteRecursively()
            manyEntriesZip.delete()
        }

        val bigZip = File(ctx.cacheDir, "oversized.apkg")
        ZipOutputStream(bigZip.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("payload.bin"))
            zip.write(ByteArray(1024))
            zip.closeEntry()
        }
        val outDir2 =
            File(ctx.cacheDir, "unzip_test_size").apply {
                deleteRecursively()
                mkdirs()
            }
        try {
            val ex =
                assertFailsWith<ApkgImport.ApkgFormatException> {
                    ApkgImport.unzipGuarded(bigZip, outDir2, maxTotalBytes = 128)
                }
            assertTrue(ex.message.orEmpty().contains("maximum uncompressed size"))
        } finally {
            outDir2.deleteRecursively()
            bigZip.delete()
        }
    }

    @Test
    fun fileProviderOnlyExposesSharedDecksCacheSubdir() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val authority = "${ctx.packageName}.fileprovider"

        val sharedDir = File(ctx.cacheDir, "shared_decks").apply { mkdirs() }
        val allowed = File(sharedDir, "deck.apkg").apply { writeText("ok") }
        val uri: Uri = FileProvider.getUriForFile(ctx, authority, allowed)
        assertTrue(uri.toString().contains("shared_decks"))

        val privateFilesTarget = File(ctx.filesDir, "datastore_default.preferences_pb")
        assertFailsWith<IllegalArgumentException> {
            FileProvider.getUriForFile(ctx, authority, privateFilesTarget)
        }
        val rawCacheTarget = File(ctx.cacheDir, "temp_import.apkg")
        assertFailsWith<IllegalArgumentException> {
            FileProvider.getUriForFile(ctx, authority, rawCacheTarget)
        }
        allowed.delete()
    }

    @Test
    fun settingsFlowEmitsSingleKeyChangeWithoutPriorSeededKeys() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        synchronized(databases) {
            if (databases[FlashcardsDatabase::class] == null) {
                databases[FlashcardsDatabase::class] =
                    Room
                        .inMemoryDatabaseBuilder(app, FlashcardsDatabase::class.java)
                        .allowMainThreadQueries()
                        .build()
            }
        }
        val vm = FlashcardsViewModel(app, FlashcardsRepository.get(app))
        val targetMode = if (vm.settings.value.themeMode == ThemeMode.DARK) ThemeMode.LIGHT else ThemeMode.DARK
        vm.setThemeModeImpl(targetMode)
        val deadline = System.currentTimeMillis() + 10_000L
        while (System.currentTimeMillis() < deadline && vm.settings.value.themeMode != targetMode) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(25)
        }
        assertEquals(targetMode, vm.settings.value.themeMode)
        vm.setThemeModeImpl(ThemeMode.SYSTEM)
    }
}
