package com.vayunmathur.logviewer.ui

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.logviewer.domain.LogDocument
import com.vayunmathur.logviewer.domain.LogKind
import com.vayunmathur.logviewer.domain.LogLevel
import com.vayunmathur.logviewer.intents.LogViewerIntents
import com.vayunmathur.logviewer.platform.LogLoadResult
import com.vayunmathur.logviewer.platform.LogViewerUiState
import com.vayunmathur.logviewer.platform.LogViewerViewModel
import com.vayunmathur.logviewer.platform.LogcatFilters
import com.vayunmathur.logviewer.platform.LogcatReader
import com.vayunmathur.logviewer.provider.BlobProvider
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression coverage for deep-audit layout, state, security, and accessibility fixes. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w1280dp-h800dp")
class LogViewerAuditTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val originalExecutor = LogcatReader.executeCommand
    private val originalMaxBytes = LogcatReader.maxLogcatBytes

    @After
    fun restoreReader() {
        LogcatReader.executeCommand = originalExecutor
        LogcatReader.maxLogcatBytes = originalMaxBytes
        Thread.interrupted()
    }

    @Test
    fun `expanded logcat renders filter side panel with level, buffer, regex, and zoom controls`() {
        val actions = FakeLogViewerActions()
        var showFilterClicks = 0
        composeRule.setContent {
            DynamicTheme {
                LogViewerScreen(
                    state =
                        LogViewerUiState(
                            loading = false,
                            title = "System log | E+ | Foo.*",
                            lines = listOf("07-15 E Tag: boom"),
                            kind = LogKind.Logcat,
                            fontSizeSp = 10f,
                            snapshotFileName = "log.txt",
                            logcat =
                                LogcatFilters(
                                    buffers = listOf("main"),
                                    level = LogLevel.Error,
                                    filterRegex = "Foo.*",
                                ),
                        ),
                    actions = actions,
                    onShowFilter = { showFilterClicks++ },
                )
            }
        }

        // Headings are marked for TalkBack navigation.
        val filtersHeading =
            SemanticsMatcher
                .keyIsDefined(SemanticsProperties.Heading)
                .and(
                    SemanticsMatcher.expectValue(
                        SemanticsProperties.Text,
                        listOf(AnnotatedString("Filters")),
                    ),
                )
        composeRule.onNode(filtersHeading).assertIsDisplayed()

        // Selecting a level chip dispatches setLevel.
        composeRule.onNodeWithText("Warn").performClick()
        assertEquals(listOf(LogLevel.Warn), actions.levelsSet)

        // The sole selected buffer cannot be deselected; adding another buffer dispatches setBuffers.
        composeRule.onNodeWithText("main").assertIsNotEnabled()
        composeRule.onNodeWithText("radio").performClick()
        assertEquals(listOf(listOf("main", "radio")), actions.buffersSet)

        // Regex edit & clear buttons dispatch properly.
        composeRule.onNodeWithText("Foo.*").performClick()
        assertEquals(1, showFilterClicks)
        composeRule.onNodeWithContentDescription("Clear").performClick()
        assertEquals(listOf(""), actions.filtersSet)

        // Accessible text size buttons dispatch zoom without needing pinch gestures.
        composeRule.onNodeWithText("10 sp").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Increase size").performClick()
        composeRule.onNodeWithContentDescription("Decrease size").performClick()
        assertEquals(2, actions.zooms.size)
        assertTrue(actions.zooms[0] > 1f)
        assertTrue(actions.zooms[1] < 1f)
    }

    @Test
    fun `parseLogcatIntent and isValidErrorReportIntent validate actions and package names`() {
        assertEquals(
            LogViewerIntents.LogcatLaunchRequest(null),
            LogViewerIntents.parseLogcatIntent(Intent(LogViewerIntents.ACTION_LOGCAT)),
        )
        assertEquals(
            LogViewerIntents.LogcatLaunchRequest("com.example.app"),
            LogViewerIntents.parseLogcatIntent(
                Intent(LogViewerIntents.ACTION_PKG_LOGCAT)
                    .putExtra(Intent.EXTRA_PACKAGE_NAME, "com.example.app"),
            ),
        )
        assertNull(LogViewerIntents.parseLogcatIntent(Intent(LogViewerIntents.ACTION_PKG_LOGCAT)))
        assertNull(LogViewerIntents.parseLogcatIntent(Intent("com.example.UNKNOWN")))
        assertNull(
            LogViewerIntents.parseLogcatIntent(
                Intent(LogViewerIntents.ACTION_LOGCAT)
                    .putExtra(Intent.EXTRA_PACKAGE_NAME, "../etc/passwd"),
            ),
        )

        assertFalse(LogViewerIntents.isValidErrorReportIntent(null))
        assertFalse(LogViewerIntents.isValidErrorReportIntent(Intent("com.example.UNKNOWN")))
        assertFalse(LogViewerIntents.isValidErrorReportIntent(Intent(LogViewerIntents.ACTION_ERROR_REPORT)))
        assertTrue(
            LogViewerIntents.isValidErrorReportIntent(
                Intent(LogViewerIntents.ACTION_ERROR_REPORT).putExtra(LogViewerIntents.EXTRA_ERROR_TYPE, "crash"),
            ),
        )
    }

    @Test
    fun `blob provider rejects write modes and enforces export size caps`() {
        val uri = BlobProvider.getUri("bounded.txt") { it.write("hello".toByteArray()) }
        val attached =
            Robolectric
                .buildContentProvider(BlobProvider::class.java)
                .create("${app.packageName}.BlobProvider")
                .get()
        assertFailsWith<SecurityException> { attached.openFile(uri, "w") }
        assertFailsWith<SecurityException> { attached.openFile(uri, "rw") }

        assertFailsWith<IOException> {
            BlobProvider.getUri("too-big.txt", maxUncompressedBytes = 10L) { out ->
                out.write("0123456789ABCDEF".toByteArray())
            }
        }
        assertFailsWith<IOException> {
            BlobProvider.getUri("too-big-compressed.txt", maxCompressedBytes = 8) { out ->
                out.write("hello world compressed payload exceeding eight bytes".toByteArray())
            }
        }
    }

    @Test
    fun `logcat reader filters unknown buffers, caps memory to tail, and restores interrupt flag`() {
        var captured: List<String>? = null
        LogcatReader.maxLogcatBytes = 25
        LogcatReader.executeCommand = { command ->
            captured = command
            listOf("oldest line 111", "middle line 222", "newest line 333").asSequence()
        }
        val loaded =
            LogcatReader.read(
                app,
                LogcatReader.Request(null, listOf("main", "--bad-flag", "radio"), LogLevel.Info, ""),
            ) as LogLoadResult.Loaded
        assertTrue(captured.orEmpty().contains("--buffer=main,radio"))
        assertEquals(listOf("newest line 333"), loaded.document.bodyLines)

        LogcatReader.executeCommand = { throw InterruptedException("cancel") }
        val interrupted =
            LogcatReader.read(
                app,
                LogcatReader.Request(null, LogcatReader.DEFAULT_BUFFERS, LogLevel.Verbose, ""),
            )
        assertTrue(interrupted is LogLoadResult.Unavailable)
        assertTrue(Thread.interrupted())
    }

    @Test
    fun `view model persists logcat filters and font size in SavedStateHandle across recreation`() {
        val handle = SavedStateHandle()
        val first = LogViewerViewModel(app, handle)
        val filters = LogcatFilters(listOf("main", "crash"), LogLevel.Warn, "Tag.*")
        val doc = LogDocument(LogKind.Logcat, null, "System log", listOf("type: logcat"), listOf("line 1"))
        first.start(
            loader = { LogLoadResult.Loaded(doc) },
            chrome = { LogViewerViewModel.Chrome(logcat = filters) },
        )
        awaitIdle(first) { !it.loading }
        first.zoom(2f) // 18f

        // Recreated ViewModel with the same SavedStateHandle restores filters and font size.
        val restored = LogViewerViewModel(app, handle)
        val savedFilters = restored.savedLogcatFilters()
        assertNotNull(savedFilters)
        assertEquals(filters, savedFilters)
        restored.start(
            loader = { LogLoadResult.Loaded(doc) },
            chrome = { LogViewerViewModel.Chrome(logcat = savedFilters) },
        )
        awaitIdle(restored) { !it.loading }
        assertEquals(18f, restored.state.value.fontSizeSp)
    }

    private fun awaitIdle(
        vm: LogViewerViewModel,
        condition: (LogViewerUiState) -> Boolean,
    ) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition(vm.state.value)) return
            Thread.sleep(5)
        }
        throw AssertionError("state never matched: ${vm.state.value}")
    }
}
