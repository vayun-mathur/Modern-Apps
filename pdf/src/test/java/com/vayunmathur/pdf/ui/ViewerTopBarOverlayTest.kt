package com.vayunmathur.pdf.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntSize
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberDrawerState
import com.vayunmathur.pdf.platform.SafeOutlineItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewerTopBarOverlayTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun readingOverlayShowsBackAndAllActionsAndReservesTopPadding() {
        val state = SafePdfViewerState(CoroutineScope(Dispatchers.Unconfined))
        val scroll = SafePdfScrollState()
        val bundle = SafePdfDocumentBundle(LoadState.Loading, null, emptyList(), true, null)
        var backs = 0
        var shares = 0

        rule.setContent {
            DynamicTheme {
                SafePdfViewerChrome(
                    state = state,
                    bundle = bundle,
                    scroll = scroll,
                    zoom = SafePdfZoomState(),
                    drawerState = rememberDrawerState(DrawerValue.Closed),
                    outlineState = rememberPdfOutlineState(),
                    pageViewer = { Box(it) { Text("ViewerBody") } },
                    searchFocus = remember { FocusRequester() },
                    onBack = { backs++ },
                    onShare = { shares++ },
                    onSaveInPlace = {},
                    onSaveCopyName = {},
                )
            }
        }

        rule.onNodeWithText("ViewerBody").assertIsDisplayed()
        assertTrue(scroll.topPaddingPx > 0f, "transparent overlay bar must reserve initial top padding")

        rule.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        assertEquals(1, backs)

        rule.onNodeWithContentDescription("Share PDF").assertIsDisplayed().performClick()
        assertEquals(1, shares)

        rule.onNodeWithContentDescription("Encrypt with password").assertIsDisplayed().performClick()
        assertTrue(state.showEncrypt)

        rule.onNodeWithContentDescription("Apply redactions").assertIsDisplayed()
        rule.onNodeWithContentDescription("Edit PDF").assertIsDisplayed()
        rule.onNodeWithContentDescription("Search").assertIsDisplayed()
    }

    @Test
    fun readingOverlayWithOutlineOpensDrawerOnTap() {
        val state = SafePdfViewerState(CoroutineScope(Dispatchers.Unconfined))
        val bundle =
            SafePdfDocumentBundle(
                loadState = LoadState.Loading,
                document = null,
                outline = listOf(SafeOutlineItem(0, 0, "Chapter 1")),
                hasRedactions = false,
                ocrEngine = null,
            )
        lateinit var outlineState: PdfOutlineState

        rule.setContent {
            DynamicTheme {
                outlineState = rememberPdfOutlineState()
                SafePdfViewerChrome(
                    state = state,
                    bundle = bundle,
                    scroll = SafePdfScrollState(),
                    zoom = SafePdfZoomState(),
                    drawerState = rememberDrawerState(DrawerValue.Closed),
                    outlineState = outlineState,
                    pageViewer = { Box(it) {} },
                    searchFocus = remember { FocusRequester() },
                    onBack = {},
                    onShare = {},
                    onSaveInPlace = {},
                    onSaveCopyName = {},
                )
            }
        }

        assertFalse(outlineState.drawerOpen)
        rule.onNodeWithContentDescription("Outline").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertTrue(outlineState.drawerOpen)
    }

    @Test
    fun tappingSearchSwitchesToScaffoldSearchAndBackRestoresOverlay() {
        val state =
            SafePdfViewerState(CoroutineScope(Dispatchers.Unconfined)).apply {
                matches = listOf(0 to Rect(0f, 0f, 10f, 10f), 0 to Rect(20f, 20f, 30f, 30f))
                matchIndex = 0
            }
        val scroll = SafePdfScrollState()
        val bundle = SafePdfDocumentBundle(LoadState.Loading, null, emptyList(), false, null)

        rule.setContent {
            DynamicTheme {
                SafePdfViewerChrome(
                    state = state,
                    bundle = bundle,
                    scroll = scroll,
                    zoom = SafePdfZoomState(),
                    drawerState = rememberDrawerState(DrawerValue.Closed),
                    outlineState = rememberPdfOutlineState(),
                    pageViewer = { Box(it) { Text("StableViewer") } },
                    searchFocus = remember { FocusRequester() },
                    onBack = {},
                    onShare = {},
                    onSaveInPlace = {},
                    onSaveCopyName = {},
                )
            }
        }

        assertTrue(scroll.topPaddingPx > 0f)
        rule.onNodeWithContentDescription("Search").performClick()
        rule.waitForIdle()

        assertTrue(state.searching)
        assertEquals(0f, scroll.topPaddingPx)
        rule.onNodeWithText("StableViewer").assertIsDisplayed()
        rule.onNodeWithText("1/2").assertIsDisplayed()
        rule.onNodeWithText("Aa").assertIsDisplayed()

        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()

        assertFalse(state.searching)
        assertTrue(scroll.topPaddingPx > 0f)
        rule.onNodeWithContentDescription("Search").assertIsDisplayed()
    }

    @Test
    fun editModeOverlayRespectsUndoRedoEnabledStateAndOpensSaveMenu() {
        val state =
            SafePdfViewerState(CoroutineScope(Dispatchers.Unconfined)).apply {
                editMode = true
                undoStack.add(EditAction(0, 1L, EditKind.ADDED))
            }
        val bundle = SafePdfDocumentBundle(LoadState.Loading, null, emptyList(), false, null)
        var savedInPlace = 0
        var savedCopyName: String? = null

        rule.setContent {
            DynamicTheme(darkTheme = true) {
                SafePdfViewerChrome(
                    state = state,
                    bundle = bundle,
                    scroll = SafePdfScrollState(),
                    zoom = SafePdfZoomState(),
                    drawerState = rememberDrawerState(DrawerValue.Closed),
                    outlineState = rememberPdfOutlineState(),
                    pageViewer = { Box(it) {} },
                    searchFocus = remember { FocusRequester() },
                    onBack = {},
                    onShare = {},
                    onSaveInPlace = { savedInPlace++ },
                    onSaveCopyName = { savedCopyName = it },
                )
            }
        }

        rule.onNodeWithContentDescription("Undo").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithContentDescription("Redo").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithContentDescription("Exit edit mode").assertIsDisplayed()

        rule.onNodeWithContentDescription("Save").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Save").assertIsDisplayed().performClick()
        assertEquals(1, savedInPlace)

        rule.onNodeWithContentDescription("Save").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Save as…").assertIsDisplayed().performClick()
        assertEquals("edited.pdf", savedCopyName)
    }

    @Test
    fun scrollStateWithTopPaddingPreservesBottomReachAndZoomCentroid() {
        val scroll =
            SafePdfScrollState().apply {
                viewportSize = IntSize(612, 800)
                pageCount = 3
                topPaddingPx = 120f
            }
        // Total height = 3 * 792 = 2376; effective height = 800 - 120 = 680; range = 1696.
        assertEquals(2376f - 680f, scroll.range(1f), 0.5f)

        scroll.scrollToPage(1, 1f)
        assertEquals(792f, scroll.scrollPx, 0.5f)

        // Zooming around centroidY = 520 (400px below topPadding) keeps docY = 792 + 400 = 1192 fixed:
        // newScroll = 1192 - 400 / 2 = 992.
        scroll.zoomAround(520f, 1f, 2f)
        assertEquals(992f, scroll.scrollPx, 0.5f)

        // Page peeking behind the transparent top bar stays inside visibleRange.
        scroll.scrollTo(792f + 20f, 1f)
        assertTrue(0 in scroll.visibleRange(1f))
    }
}
