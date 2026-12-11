package com.vayunmathur.notes

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.notes.intents.LaunchIntentContract
import com.vayunmathur.notes.intents.LaunchIntentRequest
import com.vayunmathur.notes.platform.NotesViewModel
import com.vayunmathur.notes.sync.RelayNoteProvider
import com.vayunmathur.notes.ui.InkTool
import com.vayunmathur.notes.ui.InkToolbar
import com.vayunmathur.notes.ui.NoteDetailPlaceholder
import com.vayunmathur.notes.ui.components.TagFilterChip
import com.vayunmathur.notes.ui.inkColors
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class AuditRegressionTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val repo get() = seedNotesDb(app)

    @BeforeTest
    fun clearFileProviderCache() {
        try {
            val cache =
                Class
                    .forName("androidx.core.content.FileProvider")
                    .getDeclaredField("sCache")
                    .apply { isAccessible = true }
                    .get(null) as MutableMap<*, *>
            cache.clear()
        } catch (_: Exception) {
            // Ignored if FileProvider internals change.
        }
    }

    @Test
    fun launchIntentContractRejectsPrivateFilesAndRelayAuthority() {
        val privateFile = File(app.filesDir, "wear-notes-snapshot.json")
        assertFalse(LaunchIntentContract.isAllowedExternalUri(app, Uri.fromFile(privateFile)))

        val dbFile = File(app.filesDir.parentFile, "databases/notes-db")
        assertFalse(LaunchIntentContract.isAllowedExternalUri(app, Uri.fromFile(dbFile)))

        val prefsFile = File(app.filesDir.parentFile, "shared_prefs/secure_prefs.xml")
        assertFalse(LaunchIntentContract.isAllowedExternalUri(app, Uri.fromFile(prefsFile)))

        val relayUri = RelayNoteProvider.notesUri("vault1")
        assertFalse(LaunchIntentContract.isAllowedExternalUri(app, relayUri))

        assertFalse(LaunchIntentContract.isAllowedExternalUri(app, Uri.parse("https://example.com/a.md")))
        assertFalse(LaunchIntentContract.isAllowedExternalUri(app, Uri.parse("javascript:alert(1)")))

        assertTrue(LaunchIntentContract.isAllowedExternalUri(app, Uri.parse("content://other.app/doc/1")))
        val cacheFile = File(app.cacheDir, "allowed.md")
        assertTrue(LaunchIntentContract.isAllowedExternalUri(app, Uri.fromFile(cacheFile)))
    }

    @Test
    fun launchIntentContractValidatesOpenOnPhoneSyncId() {
        val valid = Intent().putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, "abc123def456")
        assertEquals(LaunchIntentRequest.OpenBySyncId("abc123def456"), LaunchIntentContract.parse(app, valid))

        val controlChar = Intent().putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, "bad\u0000id")
        assertEquals(LaunchIntentRequest.None, LaunchIntentContract.parse(app, controlChar))

        val oversized = Intent().putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, "a".repeat(200))
        assertEquals(LaunchIntentRequest.None, LaunchIntentContract.parse(app, oversized))
    }

    @Test
    fun fileProviderOnlyExposesSharedNotesCacheSubdir() {
        val sharedDir = File(app.cacheDir, "shared_notes").apply { mkdirs() }
        val sharedFile = File(sharedDir, "ok.md").apply { writeText("hi") }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", sharedFile)
        assertTrue(uri.toString().contains("shared_notes"))

        val privateFile = File(app.filesDir, "secret.json").apply { writeText("{}") }
        assertFailsWith<IllegalArgumentException> {
            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", privateFile)
        }

        val otherCache = File(app.cacheDir, "other.tmp").apply { writeText("nope") }
        assertFailsWith<IllegalArgumentException> {
            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", otherCache)
        }
    }

    @Test
    fun viewModelPersistsSearchAndSelectedTagInSavedStateHandle() {
        val handle = SavedStateHandle()
        val first = NotesViewModel(app, repo, handle)
        first.setSearchQuery("roadmap")
        first.setSelectedTag("Work")

        val recreated = NotesViewModel(app, repo, handle)
        assertEquals("roadmap", recreated.searchQuery.value)
        assertEquals("Work", recreated.selectedTag.value)
    }

    @Test
    fun noteDetailPlaceholderShowsPromptAndCreatesNote() {
        var created = 0
        rule.setContent {
            NoteDetailPlaceholder(onCreateNote = { created++ })
        }
        rule.onNodeWithText("Select a note or create a new one").assertIsDisplayed()
        rule.onNodeWithText("New note").performClick()
        assertEquals(1, created)
    }

    @Test
    fun inkToolbarExposesAccessibleLabelsAnd48dpSwatches() {
        var pickedTool: InkTool? = null
        var pickedColor = inkColors.first()
        var redoClicks = 0
        rule.setContent {
            InkToolbar(
                tool = InkTool.Pen,
                onToolChange = { pickedTool = it },
                color = inkColors.first(),
                onColorChange = { pickedColor = it },
                width = 6f,
                onWidthChange = {},
                canUndo = true,
                canRedo = true,
                onUndo = {},
                onRedo = { redoClicks++ },
            )
        }
        rule.onNodeWithContentDescription("Pen").assertIsSelected()
        rule.onNodeWithContentDescription("Highlighter").performClick()
        assertEquals(InkTool.Highlighter, pickedTool)
        rule.onNodeWithContentDescription("Eraser").assertIsDisplayed()
        rule.onNodeWithContentDescription("Stroke width").assertIsDisplayed()
        rule.onNodeWithContentDescription("Redo").performClick()
        assertEquals(1, redoClicks)

        val redSwatch = rule.onNodeWithContentDescription("Red")
        redSwatch.performScrollTo()
        redSwatch.assertWidthIsAtLeast(48.dp)
        redSwatch.assertHeightIsAtLeast(48.dp)
        redSwatch.performClick()
        assertEquals(inkColors[2], pickedColor)
    }

    @Test
    fun tagFilterChipMeets48dpTouchTargetHeight() {
        rule.setContent {
            TagFilterChip(label = "Work", count = 3, selected = true, onClick = {})
        }
        rule.onNodeWithText("Work").assertHeightIsAtLeast(48.dp)
    }
}
