package com.vayunmathur.openassistant.ui

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.window.core.layout.WindowSizeClass.Companion.WIDTH_DP_EXPANDED_LOWER_BOUND
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.ModalDrawerSheet
import com.vayunmathur.library.ui.ModalNavigationDrawer
import com.vayunmathur.library.ui.NavigationDrawerItem
import com.vayunmathur.library.ui.NavigationSuiteScaffold
import com.vayunmathur.library.ui.NavigationSuiteType
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.currentWindowAdaptiveInfo
import com.vayunmathur.library.ui.rememberDrawerState
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.Route
import com.vayunmathur.openassistant.platform.AssistantViewModel
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import java.io.File

private val uriListSaver = listSaver<SnapshotStateList<Uri>, String>(
    save = { list -> list.map { it.toString() } },
    restore = { saved -> saved.map { it.toUri() }.toMutableStateList() },
)

/**
 * Binds [AssistantViewModel] and the nav back stack to the stateless [ChatScreen]. The
 * conversation drawer stays here: it is chrome around the chat rather than part of it, and
 * it needs the adaptive window info.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiteRTChatUi(
    backStack: NavBackStack<Route>,
    conversationId: Long,
    assistantViewModel: AssistantViewModel,
) {
    val activeConversation by assistantViewModel.conversationByIdState(conversationId)
    val filteredMessages by assistantViewModel.messagesFor(conversationId).collectAsState(initial = emptyList())
    val isRecording by assistantViewModel.isRecording.collectAsState()
    val surfaces by assistantViewModel.a2ui.surfaces.collectAsState()
    LaunchedEffect(filteredMessages) { assistantViewModel.a2ui.sync(filteredMessages) }

    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    val deleteConversationDesc = stringResource(R.string.cd_delete_conversation)

    var inputText by rememberSaveable(conversationId) { mutableStateOf("") }
    val selectedImageUris = rememberSaveable(conversationId, saver = uriListSaver) { mutableStateListOf() }
    // One copy job per picked Uri, in pick order. The Uri (and its thumbnail
    // and the enabled Send button) lands synchronously, but the file the
    // model can read only exists once copyUriToFile finishes — so Send must
    // await these jobs, exactly as it awaits the WAV writer. Reading a
    // separately filled file list at Send time could capture zero files
    // for a photo that is visibly attached, and the message then reached
    // the model text-only (#929).
    val selectedImageCopies = remember(conversationId) { mutableStateListOf<Deferred<File?>>() }
    LaunchedEffect(conversationId) {
        if (selectedImageCopies.size < selectedImageUris.size) {
            for (idx in selectedImageCopies.size until selectedImageUris.size) {
                selectedImageCopies.add(assistantViewModel.copyImageAsync(selectedImageUris[idx]))
            }
        }
    }

    val recordAudioPermission = rememberPermissionRequest(Manifest.permission.RECORD_AUDIO) { isGranted ->
        if (isGranted) {
            assistantViewModel.startRecording()
            if (!assistantViewModel.isRecording.value && assistantViewModel.recordedAudioPath.value == null) {
                messenger.show(resources.getString(R.string.mic_error))
            }
        } else {
            messenger.show(resources.getString(R.string.mic_permission_denied))
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        uris.forEach { uri ->
            if (uri !in selectedImageUris) {
                selectedImageUris.add(uri)
                selectedImageCopies.add(assistantViewModel.copyImageAsync(uri))
            }
        }
    }

    val adaptiveInfo = currentWindowAdaptiveInfo()
    val navType = if (adaptiveInfo.windowSizeClass.isWidthAtLeastBreakpoint(WIDTH_DP_EXPANDED_LOWER_BOUND)) {
        NavigationSuiteType.NavigationDrawer
    } else {
        NavigationSuiteType.None
    }

    val allConversations by assistantViewModel.conversations.collectAsState()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    LaunchedEffect(allConversations) {
        if (allConversations.isEmpty()) {
            drawerState.close()
        }
    }

    val actions = object : ChatActions {
        override fun setInputText(text: String) {
            inputText = text
        }

        override fun openConversations() {
            scope.launch { drawerState.open() }
        }

        override fun openSettings() {
            backStack.add(Route.SettingsPage)
        }

        override fun newConversation() {
            backStack.reset(Route.ConversationPage(0))
        }

        override fun addImage() {
            imagePicker.launch("image/*")
        }

        override fun removeImage(uri: Uri) {
            val idx = selectedImageUris.indexOf(uri)
            if (idx != -1) {
                selectedImageUris.removeAt(idx)
                // Both lists are appended to in the same pick callback, so
                // the same index names this Uri's copy job — even while the
                // copy is still in flight.
                if (idx < selectedImageCopies.size) selectedImageCopies.removeAt(idx).cancel()
            }
        }

        override fun record() {
            recordAudioPermission()
        }

        override fun cancelMedia() {
            selectedImageUris.clear()
            selectedImageCopies.forEach { it.cancel() }
            selectedImageCopies.clear()
            assistantViewModel.cancelRecording()
        }

        override fun send() {
            val textToSend = inputText.trim()
            if (textToSend.isEmpty() && selectedImageCopies.isEmpty() && !isRecording) return
            val newConv = resources.getString(R.string.new_conversation)
            // Snapshot and clear composer state synchronously on tap so a double-tap
            // cannot dispatch duplicate messages, and run persistence + inference in
            // viewModelScope so navigating away from ConversationPage(0) never cancels it.
            val pendingImageCopies = selectedImageCopies.toList()
            inputText = ""
            selectedImageCopies.clear()
            selectedImageUris.clear()
            assistantViewModel.submitChatMessage(
                conversationId = conversationId,
                newConversationTitle = newConv,
                text = textToSend,
                pendingImageCopies = pendingImageCopies,
                onConversationCreated = { createdId ->
                    backStack.reset(Route.ConversationPage(createdId))
                },
            )
        }
    }

    NavigationSuiteScaffold(layoutType = navType, navigationSuiteItems = {
        allConversations.forEach {
            item(
                selected = it.id == conversationId,
                onClick = { backStack.reset(Route.ConversationPage(it.id)) },
                icon = {},
                label = {
                    Text(
                        it.title,
                        Modifier.fillMaxWidth(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                badge = {
                    IconButton(
                        onClick = {
                            assistantViewModel.deleteConversation(it)
                            if (it.id == conversationId) backStack.reset(Route.ConversationPage(0))
                        },
                        modifier = Modifier.semantics { contentDescription = deleteConversationDesc },
                    ) {
                        IconDelete()
                    }
                },
            )
        }
    }) {
        ModalNavigationDrawer(
            drawerContent = {
                ModalDrawerSheet {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                        allConversations.forEach {
                            NavigationDrawerItem(
                                label = {
                                    Text(
                                        it.title,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                selected = it.id == conversationId,
                                onClick = {
                                    scope.launch { drawerState.close() }
                                    backStack.reset(Route.ConversationPage(it.id))
                                },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                icon = {},
                                badge = {
                                    IconButton(
                                        onClick = {
                                            assistantViewModel.deleteConversation(it)
                                            if (it.id == conversationId) backStack.reset(Route.ConversationPage(0))
                                        },
                                        modifier = Modifier.semantics { contentDescription = deleteConversationDesc },
                                    ) {
                                        IconDelete()
                                    }
                                },
                            )
                        }
                    }
                }
            },
            drawerState = drawerState,
            gesturesEnabled = navType == NavigationSuiteType.None && allConversations.isNotEmpty(),
        ) {
            ChatScreen(
                state = ChatUiState(
                    title = activeConversation?.title,
                    messages = filteredMessages,
                    surfaces = surfaces,
                    inputText = inputText,
                    attachments = selectedImageUris,
                    isRecording = isRecording,
                    showConversationsButton = navType == NavigationSuiteType.None && allConversations.isNotEmpty(),
                    showNewChatButton = conversationId != 0L,
                ),
                actions = actions,
            )
        }
    }
}
