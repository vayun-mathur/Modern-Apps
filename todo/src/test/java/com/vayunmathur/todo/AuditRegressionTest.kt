package com.vayunmathur.todo

import android.content.Intent
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.todo.data.TestTodoRepository
import com.vayunmathur.todo.data.TodoSettings
import com.vayunmathur.todo.data.WearTodoStore
import com.vayunmathur.todo.intents.LaunchIntentContract
import com.vayunmathur.todo.platform.TodoViewModel
import com.vayunmathur.todo.ui.TodoDetailPlaceholder
import com.vayunmathur.todo.ui.dialogs.ListEditDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

/** Regression tests covering deep-audit hardening across IPC, prefs, state, wide UI, and a11y. */
@RunWith(RobolectricTestRunner::class)
class AuditRegressionTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun launchIntentContractRejectsMalformedSyncIdAndNonTextShare() {
        assertNull(LaunchIntentContract.sanitizeSyncId(""))
        assertNull(LaunchIntentContract.sanitizeSyncId("   "))
        assertNull(LaunchIntentContract.sanitizeSyncId("bad id/with spaces"))
        assertNull(LaunchIntentContract.sanitizeSyncId("a".repeat(LaunchIntentContract.MAX_SYNC_ID_CHARS + 1)))
        assertEquals("abc_123-xyz", LaunchIntentContract.sanitizeSyncId("  abc_123-xyz "))

        val badOpen = Intent().putExtra(LaunchIntentContract.EXTRA_OPEN_TASK, "../escape")
        assertNull(LaunchIntentContract.parse(badOpen))

        val goodOpenOnPhone = Intent().putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, "sync_42")
        assertEquals(LaunchIntentContract.Request.OpenTask("sync_42"), LaunchIntentContract.parse(goodOpenOnPhone))

        val imageShare =
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_TEXT, "should be ignored")
            }
        assertNull(LaunchIntentContract.parse(imageShare))

        val oversized = (1..100).joinToString("\n") { "task $it" }
        val textShare =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "hello\u0000world\n$oversized")
            }
        val parsed = LaunchIntentContract.parse(textShare) as LaunchIntentContract.Request.QuickAdd
        assertTrue('\u0000' !in parsed.text)
        assertTrue(parsed.text.lines().size <= LaunchIntentContract.MAX_QUICK_ADD_LINES)
        assertTrue(parsed.text.length <= LaunchIntentContract.MAX_QUICK_ADD_CHARS)
    }

    @Test
    fun launchIntentContractValidatesViewKeys() {
        assertEquals("today", LaunchIntentContract.sanitizeViewKey("today"))
        assertEquals("list:abc123", LaunchIntentContract.sanitizeViewKey("list:abc123"))
        assertNull(LaunchIntentContract.sanitizeViewKey("list:"))
        assertNull(LaunchIntentContract.sanitizeViewKey("list:bad/id"))
        assertNull(LaunchIntentContract.sanitizeViewKey("tag:   "))
        assertNull(LaunchIntentContract.sanitizeViewKey("today\u0000"))
    }

    @Test
    fun todoSettingsClampsCorruptDigestMinutes() {
        assertEquals(TodoSettings.DEFAULT_DIGEST_MINUTES, TodoSettings.clampDigestMinutes(-1L))
        assertEquals(TodoSettings.DEFAULT_DIGEST_MINUTES, TodoSettings.clampDigestMinutes(24L * 60))
        assertEquals(0L, TodoSettings.clampDigestMinutes(0L))
        assertEquals(24L * 60 - 1, TodoSettings.clampDigestMinutes(24L * 60 - 1))
        assertEquals(9L * 60 + 30, TodoSettings.clampDigestMinutes(9L * 60 + 30))
    }

    @Test
    fun wearTodoStoreRecoversFromCorruptJsonFiles() {
        val dir = Files.createTempDirectory("wear-corrupt").toFile()
        try {
            val catalog = File(dir, "catalog.json").apply { writeText("{corrupt") }
            val pages = File(dir, "pages.json").apply { writeText("{corrupt") }
            val pending = File(dir, "pending.json").apply { writeText("[not-valid") }
            val store = WearTodoStore(catalog, pages, pending)
            assertTrue(
                store.catalog.value.views
                    .isEmpty(),
            )
            assertTrue(store.pages.value.isEmpty())
            assertTrue(store.pendingOps.value.isEmpty())
            store.close()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun todoViewModelPersistsQuickAddRequestInSavedStateHandle() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        TestTodoRepository.create(app).use { testRepo ->
            val settings = TodoSettings(app)
            val handle = SavedStateHandle()
            val vm = TodoViewModel(app, testRepo.repository, settings, handle)
            vm.requestQuickAdd("Buy milk tomorrow")
            assertEquals("Buy milk tomorrow", vm.quickAddRequest.value)

            val restored = TodoViewModel(app, testRepo.repository, settings, handle)
            assertEquals("Buy milk tomorrow", restored.quickAddRequest.value)
            restored.clearQuickAddRequest()
            assertNull(restored.quickAddRequest.value)
        }
    }

    @Test
    fun todoDetailPlaceholderRendersPromptAndCreatesTask() {
        var created = false
        rule.setContent {
            DynamicTheme {
                TodoDetailPlaceholder(onCreateTodo = { created = true })
            }
        }
        rule.onNodeWithText("Select a task to view or edit its details").assertIsDisplayed()
        rule.onNodeWithText("New task").performClick()
        assertTrue(created)
    }

    @Test
    fun listEditDialogColorSwatchesHave48dpTouchTargetsAndLabels() {
        rule.setContent {
            DynamicTheme {
                ListEditDialog(list = null, onSave = {}, onDelete = null, onDismiss = {})
            }
        }
        rule
            .onNodeWithContentDescription("Red")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }
}
