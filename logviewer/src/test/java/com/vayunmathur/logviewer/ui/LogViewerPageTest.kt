package com.vayunmathur.logviewer.ui

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.logviewer.Route
import com.vayunmathur.logviewer.domain.LogDocument
import com.vayunmathur.logviewer.domain.LogKind
import com.vayunmathur.logviewer.domain.LogLevel
import com.vayunmathur.logviewer.platform.LogLoadResult
import com.vayunmathur.logviewer.platform.LogViewerViewModel
import com.vayunmathur.logviewer.platform.LogcatFilters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class LogViewerPageTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val actions = FakeLogViewerActions()

    private fun page(
        vm: LogViewerViewModel,
        finishes: AtomicInteger,
    ) {
        composeRule.setContent {
            DynamicTheme {
                LogViewerPage(
                    viewModel = vm,
                    actions = actions,
                    onFinish = { finishes.incrementAndGet() },
                )
            }
        }
    }

    @Test
    fun `silently unavailable page finishes itself`() {
        val finishes = AtomicInteger(0)
        val vm = LogViewerViewModel(app, SavedStateHandle())
        vm.start(loader = { LogLoadResult.Unavailable() }, chrome = { LogViewerViewModel.Chrome() })
        page(vm, finishes)
        composeRule.waitUntil(timeoutMillis = 10_000) { finishes.get() > 0 }
        assertEquals(1, finishes.get())
    }

    @Test
    fun `unavailable with a message stays open and explains`() {
        val finishes = AtomicInteger(0)
        val vm = LogViewerViewModel(app, SavedStateHandle())
        vm.start(
            loader = { LogLoadResult.Unavailable(com.vayunmathur.logviewer.R.string.error_system_log_secondary_user) },
            chrome = { LogViewerViewModel.Chrome() },
        )
        page(vm, finishes)
        composeRule.waitUntil(timeoutMillis = 10_000) { vm.hasLoaded.value }
        composeRule
            .onNodeWithText("The device log is only available to the primary user")
            .assertIsDisplayed()
        assertEquals(0, finishes.get())
    }

    @Test
    fun `filter dialog route applies the edited regex through the result registry`() {
        val finishes = AtomicInteger(0)
        val vm = LogViewerViewModel(app, SavedStateHandle())
        vm.start(
            loader = {
                LogLoadResult.Loaded(
                    LogDocument(
                        kind = LogKind.Logcat,
                        sourcePackage = null,
                        title = "Logcat title",
                        headerLines = emptyList(),
                        bodyLines = listOf("the log body"),
                    ),
                )
            },
            chrome = {
                LogViewerViewModel.Chrome(
                    logcat = LogcatFilters(listOf("main"), LogLevel.Info, "initial.*"),
                )
            },
        )
        page(vm, finishes)
        composeRule.waitUntil(timeoutMillis = 10_000) { vm.hasLoaded.value }
        composeRule.onNodeWithContentDescription("Search").performClick()
        composeRule.onNodeWithText("Set filter").assertIsDisplayed()
        composeRule.onNodeWithText("initial.*").assertIsDisplayed()
        composeRule.onNodeWithText("Apply").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) { actions.filtersSet == listOf("initial.*") }
        composeRule.onNodeWithText("Set filter").assertDoesNotExist()
    }

    @Test
    fun `filter dialog rejects invalid regex inline without dismissing`() {
        val finishes = AtomicInteger(0)
        val vm = LogViewerViewModel(app, SavedStateHandle())
        vm.start(
            loader = {
                LogLoadResult.Loaded(
                    LogDocument(
                        kind = LogKind.Logcat,
                        sourcePackage = null,
                        title = "Logcat title",
                        headerLines = emptyList(),
                        bodyLines = listOf("the log body"),
                    ),
                )
            },
            chrome = {
                LogViewerViewModel.Chrome(
                    logcat = LogcatFilters(listOf("main"), LogLevel.Info, "initial.*"),
                )
            },
        )
        page(vm, finishes)
        composeRule.waitUntil(timeoutMillis = 10_000) { vm.hasLoaded.value }
        composeRule.onNodeWithContentDescription("Search").performClick()
        composeRule.onNodeWithText("initial.*").performTextReplacement("[unclosed")
        composeRule.onNodeWithText("Invalid regular expression").assertIsDisplayed()
        composeRule.onNodeWithText("Apply").assertIsNotEnabled()
        composeRule.onNodeWithText("Set filter").assertIsDisplayed()
        assertEquals(emptyList(), actions.filtersSet)
    }

    @Test
    fun `loaded page shows the document and stays open`() {
        val finishes = AtomicInteger(0)
        val vm = LogViewerViewModel(app, SavedStateHandle())
        vm.start(
            loader = {
                LogLoadResult.Loaded(
                    LogDocument(
                        kind = LogKind.ErrorReport,
                        sourcePackage = null,
                        title = "Report title",
                        headerLines = emptyList(),
                        bodyLines = listOf("the report body"),
                    ),
                )
            },
            chrome = { LogViewerViewModel.Chrome() },
        )
        page(vm, finishes)
        composeRule.waitUntil(timeoutMillis = 10_000) { vm.hasLoaded.value }
        composeRule.onNodeWithText("Report title").assertIsDisplayed()
        composeRule.onNodeWithText("the report body").assertIsDisplayed()
        assertEquals(0, finishes.get())
    }

    @Test
    fun `loading route holds until initial load finishes and then resolves to empty viewer`() {
        val finishes = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()
        val vm = LogViewerViewModel(app, SavedStateHandle())
        vm.start(
            loader = {
                gate.await()
                LogLoadResult.Loaded(
                    LogDocument(
                        kind = LogKind.Logcat,
                        sourcePackage = null,
                        title = "Empty log",
                        headerLines = emptyList(),
                        bodyLines = emptyList(),
                    ),
                )
            },
            chrome = { LogViewerViewModel.Chrome() },
        )
        page(vm, finishes)
        composeRule.onNodeWithText("Log Viewer").assertIsDisplayed()
        composeRule.onNodeWithText("No log entries").assertDoesNotExist()
        gate.complete(Unit)
        composeRule.waitUntil(timeoutMillis = 10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            vm.hasLoaded.value
        }
        composeRule.onNodeWithText("Empty log").assertIsDisplayed()
        composeRule.onNodeWithText("No log entries").assertIsDisplayed()
    }

    @Test
    fun `every route round-trips through serialization`() {
        for (route in listOf(Route.Loading, Route.Viewer, Route.SetFilterDialog("abc"))) {
            val encoded = Json.encodeToString(Route.serializer(), route)
            assertEquals(route, Json.decodeFromString(Route.serializer(), encoded))
        }
    }
}
