package com.vayunmathur.openassistant.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.domain.TOOL_ACTIVITY_ROLE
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
    val openSettingsDesc = stringResource(R.string.cd_open_settings)
    val newConversationDesc = stringResource(R.string.cd_new_conversation)
    val openConversationsDesc = stringResource(R.string.cd_open_conversations)

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.size - 1)
    }

    AppScaffold(
        title = state.title ?: stringResource(R.string.new_conversation),
        alignment = AppBarAlignment.Center,
        actions = {
            IconButton(
                onClick = { actions.openSettings() },
                modifier = Modifier.semantics { contentDescription = openSettingsDesc },
            ) { IconSettings() }
            if (state.showNewChatButton) {
                IconButton(
                    onClick = { actions.newConversation() },
                    modifier = Modifier.semantics { contentDescription = newConversationDesc },
                ) { IconAdd() }
            }
        },
        navigationIcon = {
            if (state.showConversationsButton) {
                IconButton(
                    onClick = { actions.openConversations() },
                    modifier = Modifier.semantics { contentDescription = openConversationsDesc },
                ) { IconMenu() }
            }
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
            Box(
                modifier = Modifier.fillMaxWidth().windowInsetsPadding(composerInsets),
                contentAlignment = Alignment.Center,
            ) {
                ChatInput(
                    modifier = Modifier.widthIn(max = DesktopContentMaxWidth),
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
            }
        },
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            if (state.messages.isEmpty()) {
                EmptyState(title = stringResource(R.string.chat_empty_prompt))
            } else {
                SelectionContainer {
                    // Only the latest A2UI surface stays interactive; older cards are inert scrollback.
                    val latestA2uiMessageId =
                        remember(state.messages) {
                            state.messages.lastOrNull { it.a2ui != null }?.id
                        }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                    ) {
                        itemsIndexed(state.messages, key = { _, msg -> msg.id }) { index, msg ->
                            val topGap =
                                when {
                                    index == 0 -> 0.dp
                                    state.messages[index - 1].role == TOOL_ACTIVITY_ROLE -> 2.dp
                                    else -> 16.dp
                                }
                            Box(Modifier.padding(top = topGap)) {
                                ChatBubble(
                                    msg,
                                    state.surfaces[a2uiSurfaceId(msg.id)],
                                    a2uiEnabled = msg.id == latestA2uiMessageId,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
