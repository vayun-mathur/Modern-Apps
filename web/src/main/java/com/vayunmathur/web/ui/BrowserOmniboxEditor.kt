package com.vayunmathur.web.ui

// SCAFFOLD SEARCH EXCEPTION: browser omnibox is navigation chrome, not screen search; the editable address field is anchored to its suggestions overlay and needs TextFieldValue selection control, Uri IME navigation submit and bottom docking, which the String-typed top-title ScaffoldSearch field cannot host

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.web.R
import com.vayunmathur.web.platform.SearchEngine
import com.vayunmathur.web.platform.WebViewModel

/**
 * The editing omnibox: the focused address field plus its suggestions. A short
 * window (landscape phone, squat desktop split) has no room for a bottom field
 * plus suggestions plus keyboard, so the field docks at the top regardless of
 * the toolbar-edge setting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OmniboxEditor(
    viewModel: WebViewModel,
    bookmarks: List<com.vayunmathur.web.data.Bookmark>,
    history: List<com.vayunmathur.web.data.HistoryEntry>,
    searchFocusRequester: FocusRequester,
    onNavigate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    OmniboxEditorContent(
        currentDraft = viewModel.searchDraft,
        onDraftChange = { viewModel.searchDraft = it },
        searchEngine = viewModel.searchEngine,
        searchBarAtBottom = viewModel.searchBarAtBottom,
        bookmarks = bookmarks,
        history = history,
        searchFocusRequester = searchFocusRequester,
        onNavigate = onNavigate,
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OmniboxEditorContent(
    currentDraft: String,
    onDraftChange: (String) -> Unit,
    searchEngine: SearchEngine,
    searchBarAtBottom: Boolean,
    bookmarks: List<com.vayunmathur.web.data.Bookmark>,
    history: List<com.vayunmathur.web.data.HistoryEntry>,
    searchFocusRequester: FocusRequester,
    onNavigate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val filteredBookmarks = remember(currentDraft, bookmarks) {
        if (currentDraft.isBlank()) bookmarks.take(5)
        else bookmarks.filter { it.url.contains(currentDraft, true) || it.title.contains(currentDraft, true) }.take(8)
    }
    val filteredHistory = remember(currentDraft, history) {
        if (currentDraft.isBlank()) history.take(10)
        else history.filter { it.url.contains(currentDraft, true) || it.title.contains(currentDraft, true) }.take(15)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val effectiveAtBottom = searchBarAtBottom && maxHeight >= 480.dp
        // Local field state, keyed once: re-creating TextFieldValue on every
        // keystroke (remember(searchDraft)) pinned the cursor to the end and
        // reset the internal scroll offset, so mid-URL edits were impossible
        // and dragging the cursor left never scrolled. External changes
        // (tab switch) still reset via the LaunchedEffect below.
        var fieldValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(currentDraft, TextRange(currentDraft.length)))
        }
        LaunchedEffect(currentDraft) {
            if (currentDraft != fieldValue.text) {
                fieldValue = TextFieldValue(currentDraft, TextRange(currentDraft.length))
            }
        }
        val omniboxField: @Composable (Modifier) -> Unit = { fieldModifier ->
            OutlinedTextField(
                value = fieldValue,
                onValueChange = {
                    fieldValue = it
                    onDraftChange(it.text)
                },
                modifier = fieldModifier
                    .focusRequester(searchFocusRequester)
                    .onFocusChanged { focus ->
                        if (focus.isFocused) {
                            fieldValue = fieldValue.copy(selection = TextRange(0, fieldValue.text.length))
                        }
                    },
                // Same text size as the read-only address pill in
                // BrowserChrome, so tapping the bar to edit does not
                // shrink the text under the user's finger. The editing
                // field keeps the Material field's natural height,
                // which holds bodyMedium comfortably.
                textStyle = MaterialTheme.typography.bodyMedium,
                placeholder = {
                    Text(
                        stringResource(R.string.search_with_engine_or_enter_address, SearchEngine.effective(searchEngine).displayName),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = { IconSearch() },
                trailingIcon = if (fieldValue.text.isNotEmpty()) {
                    {
                        val clearDesc = stringResource(R.string.clear_address)
                        IconButton(
                            onClick = {
                                fieldValue = TextFieldValue("")
                                onDraftChange("")
                            },
                            modifier = Modifier.semantics { contentDescription = clearDesc },
                        ) { IconClose() }
                    }
                } else null,
                shape = RoundedCornerShape(28.dp),
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Search,
                ),
                keyboardActions = KeyboardActions(onSearch = {
                    val trimmed = fieldValue.text.trim()
                    if (trimmed.isNotEmpty()) {
                        onNavigate(trimmed)
                    }
                })
            )
        }
        val dismissOmnibox: @Composable () -> Unit = {
            val closeDesc = stringResource(R.string.close_address_bar)
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.semantics { contentDescription = closeDesc },
            ) { IconClose() }
        }
        val suggestions: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit = { paddingValues ->
            OmniboxSuggestions(
                currentDraft = currentDraft,
                filteredBookmarks = filteredBookmarks,
                filteredHistory = filteredHistory,
                searchEngine = searchEngine,
                onNavigate = onNavigate,
                paddingValues = paddingValues,
                atBottom = effectiveAtBottom,
            )
        }
        if (effectiveAtBottom) {
            AppScaffold(
                topBar = {},
                bottomBar = {
                    Surface(Modifier.fillMaxWidth()) {
                        Row(
                            // bottomBar slot: Scaffold insets only the content,
                            // never lifts the bar — so the editing bar claims
                            // navigationBars ∪ ime itself (union, not sum: the
                            // keyboard already covers the nav bar), riding flush
                            // onto the keyboard instead of hiding under it. The
                            // suggestions' bottom padding is this bar's measured
                            // height, so nothing is double-padded.
                            modifier = Modifier
                                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                                .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            dismissOmnibox()
                            omniboxField(Modifier.weight(1f))
                        }
                    }
                },
            ) { paddingValues -> suggestions(paddingValues) }
        } else {
            AppScaffold(
                title = { omniboxField(Modifier.fillMaxWidth()) },
                navigationIcon = dismissOmnibox,
            ) { paddingValues -> suggestions(paddingValues) }
        }
    }
}
