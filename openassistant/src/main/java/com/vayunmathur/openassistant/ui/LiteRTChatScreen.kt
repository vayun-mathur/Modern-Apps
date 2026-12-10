package com.vayunmathur.openassistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.domain.a2uiSurfaceId

/**
 * The chat itself, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 * Split from LiteRTChatUi.kt to satisfy the one-public-composable-per-file lint rule.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: ChatUiState,
    actions: ChatActions,
    // The composer's bottom inset: navigationBars ∪ ime by default.
    // A parameter only so tests can inject an IME height — Robolectric
    // cannot raise a real keyboard (see ChatUiComposeTest).
    composerInsets: WindowInsets = WindowInsets.navigationBars.union(WindowInsets.ime),
) {
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.size - 1)
    }

    AppScaffold(
        title = state.title ?: stringResource(R.string.new_conversation),
        alignment = AppBarAlignment.Center,
        actions = {
            IconButton({ actions.openSettings() }) { IconSettings() }
            if (state.showNewChatButton) IconButton({ actions.newConversation() }) { IconAdd() }
        },
        navigationIcon = {
            if (state.showConversationsButton) IconButton({ actions.openConversations() }) { IconMenu() }
        },
        bottomBar = {
            // The bottomBar slot sits outside the shared Scaffold
            // wrapper's content, which consumes navigationBars ∪ ime
            // for content only — so the composer must claim that union
            // itself (the EditorBottomBar / BottomAppBar pattern), or
            // it stays at the screen bottom behind the keyboard. Union,
            // not sum: a visible keyboard already covers the nav bar.
            // The scaffold measures this bar (inset included) into the
            // content padding, so the message list lifts exactly once.
            ChatInput(
                Modifier.windowInsetsPadding(composerInsets),
                inputText = state.inputText,
                onTextChange = { actions.setInputText(it) },
                selectedImageUris = state.attachments,
                isRecording = state.isRecording,
                onAddImage = { actions.addImage() },
                onRecord = { actions.record() },
                onSend = { actions.send() },
                onCancelMedia = { actions.cancelMedia() },
                onRemoveImage = { actions.removeImage(it) },
            )
        },
    ) { padding ->
        if (state.messages.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.chat_empty_prompt),
                modifier = Modifier.padding(padding),
            )
        } else {
            SelectionContainer {
                // Only the latest A2UI surface stays interactive; older cards are inert scrollback.
                val latestA2uiMessageId = remember(state.messages) {
                    state.messages.lastOrNull { it.a2ui != null }?.id
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.padding(padding).fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(state.messages, key = { it.id }) {
                        ChatBubble(
                            it,
                            state.surfaces[a2uiSurfaceId(it.id)],
                            a2uiEnabled = it.id == latestA2uiMessageId,
                        )
                    }
                }
            }
        }
    }
}
