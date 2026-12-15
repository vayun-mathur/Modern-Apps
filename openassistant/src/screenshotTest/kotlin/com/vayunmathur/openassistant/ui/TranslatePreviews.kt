package com.vayunmathur.openassistant.ui

import android.graphics.Bitmap
import androidx.a2ui.engine.model.A2uiCoreSurfaceModel
import androidx.a2ui.model.protocol.A2uiComponentPayload
import androidx.a2ui.model.protocol.A2uiDataPath
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalDrawerSheet
import com.vayunmathur.library.ui.ModalNavigationDrawer
import com.vayunmathur.library.ui.NavigationDrawerItem
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberDrawerState
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.data.Message
import com.vayunmathur.openassistant.domain.WakeWordState
import com.vayunmathur.openassistant.domain.WearQueryState
import com.vayunmathur.openassistant.platform.AssistantCatalog
import com.vayunmathur.openassistant.platform.ComposeComponentRegistry
import com.vayunmathur.openassistant.platform.ComposeDataModel
import androidx.wear.compose.material.MaterialTheme as WearMaterialTheme

/** Phone-shaped, roughly 1080x2340 at xxhdpi — matches store previews. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Round watch, 454x454px class (227dp at 320dpi). */
private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

/**
 * Translation-context screenshot previews (`group = "translate"`) for `:openassistant`.
 *
 * Covers non-store states (empty chat, voice/photo attachments, recording card, A2UI stepper,
 * error replies, conversation drawer, snackbars, wake-word status variants, and Wear error/idle
 * states) so `metadata_data/photos/openassistant/strings.json` has an exact red-box entry for
 * every translatable UI string without cluttering F-Droid store listings.
 */
class TranslatePreviews {

    private fun message(
        id: Long,
        role: String,
        text: String,
        hasAudio: Boolean = false,
        a2ui: String? = null,
    ) = Message(
        conversationId = 1,
        text = text,
        role = role,
        hasAudio = hasAudio,
        a2ui = a2ui,
        id = id,
    )

    private fun buildStepperSurface(surfaceId: String): A2uiCoreSurfaceModel {
        val dataModel = ComposeDataModel().apply {
            update(A2uiDataPath("/qty"), 2L)
        }
        val registry = ComposeComponentRegistry().apply {
            update(
                listOf(
                    A2uiComponentPayload("root", "Card", mapOf("child" to "col")),
                    A2uiComponentPayload("col", "Column", mapOf("children" to listOf("title", "stepper"))),
                    A2uiComponentPayload("title", "Text", mapOf("text" to "Servings", "variant" to "title")),
                    A2uiComponentPayload(
                        "stepper",
                        "QuantityStepper",
                        mapOf("value" to mapOf("path" to "/qty"), "min" to 1, "max" to 6),
                    ),
                ),
            )
        }
        return A2uiCoreSurfaceModel(
            id = surfaceId,
            catalog = AssistantCatalog(urlOpener = {}, messageFormatter = { pattern, _, _ -> pattern }),
            dataModel = dataModel,
            componentRegistry = registry,
            onDispatchAction = {},
            onDispatchError = {},
        )
    }

    @Composable
    private fun ChatWithSnackbar(messageRes: Int) {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ChatScreen(
                    state = ChatUiState(
                        title = "Weeknight dinner",
                        messages = listOf(
                            message(1, "user", "What can I make in 15 minutes?"),
                            message(2, "assistant", "Try garlic olive oil pasta with chili flakes and parsley."),
                        ),
                        showConversationsButton = true,
                        showNewChatButton = true,
                    ),
                    actions = ChatActions.Noop,
                )
                Surface(
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shape = RoundedCornerShape(4.dp),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 96.dp),
                ) {
                    Text(
                        text = stringResource(messageRes),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun SettingsWakeStatePreview(
        wakeWordEnabled: Boolean,
        wakeWordState: WakeWordState,
    ) {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state = SettingsUiState(
                    memories = emptyList(),
                    systemPrompt = "You are a helpful local assistant.",
                    wakeWordEnabled = wakeWordEnabled,
                    wakeWordState = wakeWordState,
                ),
                actions = SettingsActions.Noop,
            )
        }
    }

    @Composable
    private fun WearTranslateRound(
        state: WearQueryState,
        linkState: WearLinkState,
    ) {
        PreviewStringCapture {
            WearMaterialTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(WearMaterialTheme.colors.background),
                ) {
                    WearAssistantScreen(
                        state = state,
                        linkState = linkState,
                        onMicTap = {},
                        onStopSpeakingTap = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "90-chat-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90ChatEmpty() {
        DynamicTheme(darkTheme = true) {
            ChatScreen(
                state = ChatUiState(
                    messages = emptyList(),
                    showConversationsButton = true,
                ),
                actions = ChatActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-chat-media-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ChatMediaAndErrors() {
        DynamicTheme(darkTheme = true) {
            val context = LocalContext.current
            val thumbPx = with(LocalDensity.current) { 80.dp.roundToPx() }
            val previewUri = remember { "file:///preview/photo.jpg".toUri() }
            remember(context, thumbPx, previewUri) {
                val bmp = Bitmap.createBitmap(thumbPx, thumbPx, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(0xFF4F6D7A.toInt())
                }
                ImageLoader.get(context).memoryCache?.put("chat-attach-$previewUri|${thumbPx}x$thumbPx||", bmp)
            }
            val stepperSurface = remember { buildStepperSurface("m2") }
            val errorText = stringResource(R.string.error_prefix, "Message is too long")
            ChatScreen(
                state = ChatUiState(
                    title = "Recipe scaling",
                    messages = listOf(
                        message(1, "user", "", hasAudio = true),
                        message(2, "assistant", "Adjust the servings below:", a2ui = "{}"),
                        message(3, "user", "Summarize this long transcript."),
                        message(4, "assistant", errorText),
                    ),
                    surfaces = mapOf("m2" to stepperSurface),
                    attachments = listOf(previewUri),
                    isRecording = true,
                    showConversationsButton = true,
                    showNewChatButton = true,
                ),
                actions = ChatActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-conversation-drawer", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ConversationDrawer() {
        DynamicTheme(darkTheme = true) {
            val deleteConversationDesc = stringResource(R.string.cd_delete_conversation)
            val drawerState = rememberDrawerState(DrawerValue.Open)
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet {
                        Column(Modifier.padding(vertical = 8.dp)) {
                            listOf("Weeknight dinner", "Trip to Lisbon", "Recipe scaling").forEachIndexed { idx, title ->
                                NavigationDrawerItem(
                                    label = {
                                        Text(
                                            title,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    selected = idx == 0,
                                    onClick = {},
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                    icon = {},
                                    badge = {
                                        IconButton(
                                            onClick = {},
                                            modifier = Modifier.semantics {
                                                contentDescription = deleteConversationDesc
                                            },
                                        ) {
                                            IconDelete()
                                        }
                                    },
                                )
                            }
                        }
                    }
                },
            ) {
                ChatScreen(
                    state = ChatUiState(
                        title = "Weeknight dinner",
                        messages = emptyList(),
                        showConversationsButton = true,
                        showNewChatButton = true,
                    ),
                    actions = ChatActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-snackbar-copied", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93SnackbarCopied() {
        ChatWithSnackbar(R.string.copied)
    }

    @PreviewTest
    @Preview(name = "94-snackbar-mic-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94SnackbarMicError() {
        ChatWithSnackbar(R.string.mic_error)
    }

    @PreviewTest
    @Preview(name = "95-snackbar-mic-permission", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95SnackbarMicPermission() {
        ChatWithSnackbar(R.string.mic_permission_denied)
    }

    @PreviewTest
    @Preview(name = "96-snackbar-open-app-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SnackbarOpenAppFailed() {
        ChatWithSnackbar(R.string.error_open_app_failed)
    }

    @PreviewTest
    @Preview(name = "97-snackbar-open-link-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97SnackbarOpenLinkFailed() {
        ChatWithSnackbar(R.string.error_open_link_failed)
    }

    @PreviewTest
    @Preview(name = "98-settings-wake-starting", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98SettingsWakeStarting() {
        SettingsWakeStatePreview(wakeWordEnabled = true, wakeWordState = WakeWordState.STARTING)
    }

    @PreviewTest
    @Preview(name = "99-settings-wake-listening", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99SettingsWakeListening() {
        SettingsWakeStatePreview(wakeWordEnabled = true, wakeWordState = WakeWordState.LISTENING)
    }

    @PreviewTest
    @Preview(name = "910-settings-wake-paused", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview910SettingsWakePaused() {
        SettingsWakeStatePreview(wakeWordEnabled = true, wakeWordState = WakeWordState.PAUSED)
    }

    @PreviewTest
    @Preview(name = "911-settings-wake-no-dsp", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview911SettingsWakeNoDsp() {
        SettingsWakeStatePreview(wakeWordEnabled = false, wakeWordState = WakeWordState.HARDWARE_UNAVAILABLE)
    }

    @PreviewTest
    @Preview(name = "912-settings-wake-unsupported", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview912SettingsWakeUnsupported() {
        SettingsWakeStatePreview(wakeWordEnabled = false, wakeWordState = WakeWordState.KEYPHRASE_UNSUPPORTED)
    }

    @PreviewTest
    @Preview(name = "913-settings-wake-enrollment", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview913SettingsWakeNeedsEnrollment() {
        SettingsWakeStatePreview(wakeWordEnabled = false, wakeWordState = WakeWordState.NEEDS_ENROLLMENT)
    }

    @PreviewTest
    @Preview(name = "914-settings-wake-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview914SettingsWakeError() {
        SettingsWakeStatePreview(wakeWordEnabled = false, wakeWordState = WakeWordState.ERROR)
    }

    @PreviewTest
    @Preview(name = "915-settings-wake-perm-denied", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview915SettingsWakePermDenied() {
        SettingsWakeStatePreview(wakeWordEnabled = false, wakeWordState = WakeWordState.PERMISSION_DENIED)
    }

    @PreviewTest
    @Preview(name = "916-wear-watch-app-missing", device = ROUND, group = "translate")
    @Composable
    fun Preview916WearWatchAppMissing() {
        WearTranslateRound(
            state = WearQueryState.Idle,
            linkState = WearLinkState.NotInstalled,
        )
    }

    @PreviewTest
    @Preview(name = "917-wear-phone-unreachable", device = ROUND, group = "translate")
    @Composable
    fun Preview917WearPhoneUnreachable() {
        WearTranslateRound(
            state = WearQueryState.Idle,
            linkState = WearLinkState.Unavailable,
        )
    }

    @PreviewTest
    @Preview(name = "918-wear-listening", device = ROUND, group = "translate")
    @Composable
    fun Preview918WearListening() {
        WearTranslateRound(
            state = WearQueryState.Listening(partial = ""),
            linkState = WearLinkState.Connected("Pixel"),
        )
    }

    @PreviewTest
    @Preview(name = "919-wear-timeout", device = ROUND, group = "translate")
    @Composable
    fun Preview919WearTimeout() {
        WearTranslateRound(
            state = WearQueryState.Failed(stringResource(R.string.error_inference_timeout)),
            linkState = WearLinkState.Connected("Pixel"),
        )
    }

    @PreviewTest
    @Preview(name = "920-wear-empty-reply", device = ROUND, group = "translate")
    @Composable
    fun Preview920WearEmptyReply() {
        WearTranslateRound(
            state = WearQueryState.Failed(stringResource(R.string.error_empty_reply)),
            linkState = WearLinkState.Connected("Pixel"),
        )
    }

    @PreviewTest
    @Preview(name = "921-wear-engine-failed", device = ROUND, group = "translate")
    @Composable
    fun Preview921WearEngineFailed() {
        WearTranslateRound(
            state = WearQueryState.Failed(stringResource(R.string.error_ai_engine_failed)),
            linkState = WearLinkState.Connected("Pixel"),
        )
    }

    @PreviewTest
    @Preview(name = "922-enrollment", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview922Enrollment() {
        PreviewStringCapture {
            DynamicTheme(darkTheme = true) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(stringResource(R.string.wake_word_enroll))
                    Text(stringResource(R.string.enrollment_title))
                    Text(stringResource(R.string.enrollment_instructions, "Hey Assistant"))
                    Text(stringResource(R.string.enrollment_progress, 1, 3))
                    Text(stringResource(R.string.enrollment_listening))
                    Text(stringResource(R.string.enrollment_storing))
                    Text(stringResource(R.string.enrollment_done))
                    Text(stringResource(R.string.enrollment_failed))
                    Text(stringResource(R.string.enrollment_mic_denied))
                    Text(stringResource(R.string.enrollment_record))
                    Text(stringResource(R.string.enrollment_finish))
                }
            }
        }
    }
}
