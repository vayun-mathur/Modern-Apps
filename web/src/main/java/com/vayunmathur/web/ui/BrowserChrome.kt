package com.vayunmathur.web.ui

// SCAFFOLD SEARCH EXCEPTION: browser omnibox is navigation chrome, not screen search; the read-only address pill sits in the bespoke movable top/bottom browser toolbar, which has no AppScaffold search slot, and tapping it opens the omnibox editor overlay — the pill itself never edits or filters
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.TopAppBarDefaults
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.web.R
import com.vayunmathur.web.platform.SearchEngine

/**
 * Diameter of the circular tab-count indicator, and therefore the
 * height of the omnibox beside it: the two chrome controls share one
 * size so the bar reads as one row of equal-height controls.
 *
 * Sized like Vanadium's (Chromium's) omnibox: a full-width rounded
 * bar with comfortable height for the text inside it, not a compact
 * chip. The address text is `bodyMedium` (14 sp / 20 sp line height);
 * a Material outlined field spends 12 dp of vertical content padding
 * above and below that text, so the field needs at least
 * 20 + 12 + 12 = 44 dp before the glyphs stop being clipped. 48 dp
 * gives that budget a little breathing room while still fitting the
 * 64 dp top-app-bar row beside the overflow button. The previous
 * 36 dp height could not hold even `bodySmall` (16 sp line height
 * plus the same 24 dp of padding is already 40 dp), so the text was
 * cramped and clipped no matter how it was padded. No shared repo
 * dimension exists for this — `library.ui.Spacing` is spacing, not
 * control sizes.
 */
internal val ChromeControlHeight = 48.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowserChrome(
    omniboxText: String,
    tabCount: Int,
    searchEngine: SearchEngine = SearchEngine.DEFAULT,
    progress: Float = 0f,
    atBottom: Boolean = false,
    tabCountLabel: String = tabCount.toString(),
    controlsEnabled: Boolean = true,
    isRefreshing: Boolean = false,
    refreshEnabled: Boolean = true,
    onOmniboxClick: () -> Unit = {},
    onTabSwitcherClick: () -> Unit = {},
    onMenuClick: () -> Unit = {},
    menu: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val bar: @Composable () -> Unit = {
        // At the bottom, TopAppBar's hardcoded top inset would be a status bar's
        // height of dead space, and nothing else applies the navigation bar inset.
        // The bar's own container color stops at the padding, so the surface is
        // painted here instead to reach the screen edge.
        //
        // A bar in Scaffold's bottomBar slot must claim its insets itself: the
        // shared Scaffold wrapper unions IME into the *content* insets, but M3
        // Scaffold replaces the content's bottom inset with the bottom bar's
        // measured height and never lifts the bar itself. So the bottom bar
        // pads by navigationBars ∪ ime (union, not sum — a visible keyboard
        // already covers the navigation bar), exactly like library.ui's
        // BottomAppBar/BottomNavBar. That rides the bar flush onto the
        // keyboard with no gap, and because Scaffold then insets the content
        // by the bar's full measured height (padding included), the page is
        // not double-padded either.
        val barModifier = if (atBottom) {
            Modifier
                .background(MaterialTheme.colorScheme.surface)
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .consumeWindowInsets(WindowInsets.statusBars)
        } else {
            Modifier
        }
        val expanded = isExpandedWidth()
        val tabSwitcherDesc = if (tabCount > 0) {
            pluralStringResource(R.plurals.tab_switcher_desc, tabCount, tabCount)
        } else {
            stringResource(R.string.tab_switcher_open)
        }
        Column(barModifier) {
            // The progress bar belongs against the web content, so it moves to the
            // far side of the toolbar when the toolbar moves to the bottom.
            if (atBottom) PageProgress(progress)
            TopAppBar(
                title = {
                    val pillModifier = if (expanded) {
                        Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()
                    } else {
                        Modifier.fillMaxWidth()
                    }
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        DisplayOnlyAddressPill(
                            fullUrl = omniboxText,
                            searchEngine = searchEngine,
                            enabled = controlsEnabled,
                            onClick = onOmniboxClick,
                            modifier = pillModifier,
                        )
                    }
                },
                actions = {
                    // A true circle of ChromeControlHeight diameter, not a
                    // pill whose width grows with the digit count. The
                    // clickable area is exactly the circle it was before
                    // (same height) inside the TopAppBar row.
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .size(ChromeControlHeight)
                            .clip(CircleShape)
                            .semantics {
                                role = Role.Button
                                contentDescription = tabSwitcherDesc
                            }
                            .clickable(enabled = controlsEnabled, onClick = onTabSwitcherClick)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = tabCountLabel,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = onMenuClick, enabled = controlsEnabled) { IconMoreVert() }
                    menu()
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
            if (!atBottom) PageProgress(progress)
        }
    }
    AppScaffold(
        topBar = { if (!atBottom) bar() },
        bottomBar = { if (atBottom) bar() },
        isRefreshing = isRefreshing,
        refreshEnabled = refreshEnabled,
        content = content,
    )
}

/** The page load indicator, drawn only while a load is actually in flight. */
@Composable
private fun PageProgress(progress: Float) {
    if (progress in 0.01f..0.99f) {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(2.dp))
    }
}

@Composable
private fun DisplayOnlyAddressPill(
    fullUrl: String,
    searchEngine: SearchEngine = SearchEngine.DEFAULT,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Exactly as tall as the circular tab-count indicator beside it
    // (ChromeControlHeight, see its doc for the fit arithmetic): at
    // 48 dp the bodyMedium text plus the field's internal vertical
    // padding genuinely fits inside the pill, Vanadium-style, instead
    // of being clipped by a container shorter than its own content.
    val addressBarDescription = if (fullUrl.isNotBlank()) {
        stringResource(R.string.address_bar_with_url, fullUrl)
    } else {
        stringResource(R.string.address_bar)
    }
    val pillShape = RoundedCornerShape(28.dp)
    val outlineColor = if (enabled) {
        MaterialTheme.colorScheme.outline
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    }
    val textColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        fullUrl.isNotBlank() -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val displayText = fullUrl.ifBlank {
        stringResource(
            R.string.search_with_engine_or_enter_address,
            SearchEngine.effective(searchEngine).displayName,
        )
    }
    // Render as a single clickable outlined pill rather than stacking a tap overlay
    // over a read-only OutlinedTextField: a full-bounds clickable sibling occludes the
    // text field in Android's accessibility tree, hiding both the URL and search-engine
    // hint from TalkBack and instrumentation.
    Surface(
        shape = pillShape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, outlineColor),
        modifier = modifier
            .fillMaxWidth()
            .height(ChromeControlHeight)
            .clip(pillShape)
            .semantics {
                role = Role.Button
                contentDescription = addressBarDescription
            }
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = displayText,
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
