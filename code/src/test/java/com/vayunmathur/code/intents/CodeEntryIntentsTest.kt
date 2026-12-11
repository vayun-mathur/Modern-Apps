package com.vayunmathur.code.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.code.domain.UserSnippet
import com.vayunmathur.code.domain.markdownToHtml
import com.vayunmathur.code.domain.syntax.Language
import com.vayunmathur.code.platform.CodeActions
import com.vayunmathur.code.platform.CodeUiState
import com.vayunmathur.code.platform.TabUiState
import com.vayunmathur.code.ui.FindBar
import com.vayunmathur.code.ui.FolderBrowserContent
import com.vayunmathur.code.ui.GitActions
import com.vayunmathur.code.ui.GitContent
import com.vayunmathur.code.ui.GitValues
import com.vayunmathur.code.ui.SnippetsContent
import com.vayunmathur.code.ui.TabStrip
import com.vayunmathur.code.ui.cloneTargetFor
import com.vayunmathur.code.ui.previewNeedsJavaScript
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Security, IPC validation, preview/markdown hardening, and accessibility semantics tests. */
@RunWith(RobolectricTestRunner::class)
class CodeEntryIntentsTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun rejectsNonViewEditActionsAndNullData() {
        assertNull(OpenFileIntentContract.parse(context, null))
        assertNull(OpenFileIntentContract.parse(context, Intent(Intent.ACTION_MAIN)))
        assertNull(OpenFileIntentContract.parse(context, Intent(Intent.ACTION_VIEW)))
        val sendIntent = Intent(Intent.ACTION_SEND).apply { data = Uri.parse("content://other.app/file.txt") }
        assertNull(OpenFileIntentContract.parse(context, sendIntent))
    }

    @Test
    fun acceptsExternalContentAndExternalFileUris() {
        val contentUri = Uri.parse("content://com.example.docs/document/42")
        val contentReq = OpenFileIntentContract.parse(context, Intent(Intent.ACTION_VIEW, contentUri))
        assertNotNull(contentReq)
        assertEquals(contentUri, contentReq.uri)

        val dir = Files.createTempDirectory("code-intent-ext").toFile()
        try {
            val file = File(dir, "hello.kt").apply { writeText("fun main() {}") }
            val fileReq = OpenFileIntentContract.parse(context, Intent(Intent.ACTION_EDIT, Uri.fromFile(file)))
            assertNotNull(fileReq)
            assertEquals(Uri.fromFile(file), fileReq.uri)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsAppPrivateFileUrisAndSymlinkEscapes() {
        val privateFile = File(context.filesDir, "datastore/code_editor.preferences_pb")
        privateFile.parentFile?.mkdirs()
        privateFile.writeText("secret")
        try {
            val direct = Intent(Intent.ACTION_VIEW, Uri.fromFile(privateFile))
            assertNull(OpenFileIntentContract.parse(context, direct))

            val cacheFile = File(context.cacheDir, "cached.txt").apply { writeText("cached") }
            assertNull(OpenFileIntentContract.parse(context, Intent(Intent.ACTION_VIEW, Uri.fromFile(cacheFile))))

            val externalDir = Files.createTempDirectory("code-intent-sym").toFile()
            try {
                val link = File(externalDir, "escape.kt").toPath()
                Files.createSymbolicLink(link, privateFile.toPath())
                val symIntent = Intent(Intent.ACTION_VIEW, Uri.fromFile(link.toFile()))
                assertNull(OpenFileIntentContract.parse(context, symIntent))
            } finally {
                externalDir.deleteRecursively()
            }
        } finally {
            privateFile.delete()
        }
    }

    @Test
    fun rejectsUnsupportedSchemesAndOwnContentAuthority() {
        assertFalse(isSafeExternalFileUri(context, Uri.parse("javascript:alert(1)")))
        assertFalse(isSafeExternalFileUri(context, Uri.parse("https://example.com/a.kt")))
        assertFalse(isSafeExternalFileUri(context, Uri.parse("file:///tmp/a\u0000b.kt")))
        val ownAuthority = Uri.parse("content://${context.packageName}.provider/prefs")
        assertFalse(isSafeExternalFileUri(context, ownAuthority))
    }

    @Test
    fun previewDisablesJavaScriptForMarkdownOnly() {
        assertFalse(previewNeedsJavaScript(Language.MARKDOWN, "README.md"))
        assertFalse(previewNeedsJavaScript(Language.PLAINTEXT, "notes.markdown"))
        assertTrue(previewNeedsJavaScript(Language.PLAINTEXT, "index.html"))
        assertTrue(previewNeedsJavaScript(Language.JAVASCRIPT, "script.js"))
    }

    @Test
    fun markdownSanitizesFileContentAndIntentLinkSchemes() {
        val html =
            markdownToHtml(
                "[a](file:///etc/hosts) [b](content://a/b) [c](intent://x) [d](https://example.com)",
            )
        assertFalse(html.contains("file:///etc/hosts"))
        assertFalse(html.contains("content://a/b"))
        assertFalse(html.contains("intent://x"))
        assertTrue(html.contains("href=\"https://example.com\""))
    }

    @Test
    fun cloneTargetRejectsTraversalNames() {
        assertNull(cloneTargetFor("https://example.com/.."))
        assertNull(cloneTargetFor("https://example.com/."))
        assertNull(cloneTargetFor("https://example.com/a\\b"))
        assertNull(cloneTargetFor("   "))
        assertEquals("repo", cloneTargetFor("https://github.com/user/repo.git")?.name)
    }

    @Test
    fun findBarAndTabStripExposeContextualAccessibilityLabels() {
        rule.setContent {
            val state =
                CodeUiState(
                    tabs = listOf(TabUiState(name = "Main.kt", language = Language.KOTLIN, isDirty = true)),
                    currentIndex = 0,
                )
            TabStrip(state = state, actions = CodeActions.Noop)
            FindBar(
                query = "fun",
                replacement = "",
                caseSensitive = true,
                useRegex = false,
                regexValid = true,
                matchCount = 2,
                activeMatch = 0,
                onQueryChange = {},
                onReplacementChange = {},
                onToggleCase = {},
                onToggleRegex = {},
                onNext = {},
                onPrev = {},
                onReplace = {},
                onReplaceAll = {},
                onClose = {},
            )
        }
        rule.onNodeWithContentDescription("Close Main.kt").assertExists()
        rule.onNodeWithContentDescription("Previous match").assertExists()
        rule.onNodeWithContentDescription("Next match").assertExists()
        rule.onNodeWithContentDescription("Close find bar").assertExists()
        rule
            .onNodeWithText("1/2")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun gitContentExposesContextualLabelsAndHeadings() {
        val noopGit =
            GitActions(
                onClearMessage = {},
                onInit = {},
                onClone = {},
                onCheckout = {},
                onNewBranch = {},
                onPull = {},
                onPush = {},
                onCommit = {},
                onStage = {},
                onUnstage = {},
                onLoadDiff = { _, _ -> },
                onLoadSideBySideDiff = { _, _ -> },
                onUsername = {},
                onToken = {},
                onAuthorName = {},
                onAuthorEmail = {},
            )
        rule.setContent {
            GitContent(
                values =
                    GitValues(
                        isRepo = true,
                        busy = false,
                        message = "push rejected",
                        branch = "main",
                        branches = listOf("main"),
                        staged = listOf("a.kt"),
                        unstaged = listOf("b.kt"),
                        isClean = false,
                        username = "",
                        token = "",
                        authorName = "",
                        authorEmail = "",
                    ),
                actions = noopGit,
            )
        }
        rule.onNodeWithContentDescription("Dismiss error").assertExists()
        rule.onNodeWithContentDescription("Unstage a.kt").assertExists()
        rule.onNodeWithContentDescription("Stage b.kt").assertExists()
        rule
            .onNodeWithText("Staged changes")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun snippetsAndFolderBrowserExposeContextualLabels() {
        rule.setContent {
            SnippetsContent(
                snippets = listOf(UserSnippet("log", "println($0)")),
                onAdd = {},
                onEdit = {},
                onDelete = {},
            )
            FolderBrowserContent(
                path = "/storage/emulated/0/code",
                dirNames = listOf("src"),
                showParent = true,
                onOpenCurrent = {},
                onParent = {},
                onOpenDir = {},
            )
        }
        rule.onNodeWithContentDescription("Edit log").assertExists()
        rule.onNodeWithContentDescription("Delete log").assertExists()
        rule.onNodeWithContentDescription("Parent folder").assertExists()
    }
}
