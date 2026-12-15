package com.vayunmathur.keyboard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.keyboard.R
import com.vayunmathur.keyboard.data.ClipItem
import com.vayunmathur.keyboard.data.EmojiData
import com.vayunmathur.keyboard.data.KeyboardSettings
import com.vayunmathur.keyboard.domain.KeyboardPage
import com.vayunmathur.keyboard.domain.ShiftState
import com.vayunmathur.keyboard.platform.VoiceFailure
import com.vayunmathur.keyboard.platform.ime.EnterAction
import com.vayunmathur.keyboard.platform.ime.ImeActions
import com.vayunmathur.keyboard.platform.ime.KeyboardState
import com.vayunmathur.keyboard.platform.ime.VoiceState
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Non-store translation previews (`group = "translate"`) covering every UI string in
 * `:keyboard` with exact red-box captures in `metadata_data/photos/keyboard/strings.json`.
 */
class TranslatePreviews {

    private fun baseState(block: KeyboardState.() -> Unit = {}): KeyboardState =
        KeyboardState().apply {
            settings = KeyboardSettings(numberRow = true, showSuggestions = true, clipboardEnabled = true)
            enterAction = EnterAction.SEND
            block()
        }

    @Composable
    private fun FramedKeyboard(content: @Composable () -> Unit) {
        DynamicTheme(darkTheme = true) {
            Column(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant),
                verticalArrangement = Arrangement.Bottom,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun SetupPreview(initialScrollPx: Int) {
        DynamicTheme(darkTheme = true) {
            SetupScreenContent(
                enabled = true,
                selected = false,
                settings = KeyboardSettings(activeLayoutId = "ru", clipboardEnabled = true),
                clipboardCleared = true,
                displayedKeyHeight = 1.0f,
                testText = "",
                onTestTextChange = {},
                onEnableKeyboard = {},
                onChooseKeyboard = {},
                onKeyboardLanguages = {},
                onToggle = { _, _ -> },
                onClearClipboard = {},
                onKeyHeightChange = {},
                onKeyHeightFinished = {},
                initialScrollPx = initialScrollPx,
            )
        }
    }

    @PreviewTest
    @Preview(name = "90-setup-top", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90SetupTop() {
        SetupPreview(initialScrollPx = 0)
    }

    @PreviewTest
    @Preview(name = "91-setup-bottom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SetupBottom() {
        SetupPreview(initialScrollPx = 3000)
    }

    @PreviewTest
    @Preview(name = "92-caps-done-notice", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92CapsDoneNotice() {
        FramedKeyboard {
            val unavailable = stringResource(R.string.clipboard_image_unavailable)
            KeyboardScreen(
                state =
                    baseState {
                        page = KeyboardPage.LETTERS
                        shift = ShiftState.CAPS_LOCK
                        enterAction = EnterAction.DONE
                        notice = unavailable
                    },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-lower-go-notice", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93LowerGoNotice() {
        FramedKeyboard {
            val notSupported = stringResource(R.string.clipboard_image_not_supported)
            KeyboardScreen(
                state =
                    baseState {
                        page = KeyboardPage.LETTERS
                        shift = ShiftState.OFF
                        enterAction = EnterAction.GO
                        notice = notSupported
                    },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-phone-symbols", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94PhoneSymbols() {
        FramedKeyboard {
            KeyboardScreen(
                state =
                    baseState {
                        page = KeyboardPage.PHONE_SYMBOLS
                        basePage = KeyboardPage.PHONE
                    },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-emoji-empty-recents", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95EmojiEmptyRecents() {
        FramedKeyboard {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 30.dp)) {
                    EmojiPage(
                        data = EmojiData.BUILTIN,
                        recents = emptyList(),
                        keyHeight = 52.dp,
                        rows = 4,
                        onEmoji = {},
                        onSearch = {},
                        onBackspace = {},
                        onBack = {},
                        initialCategory = 0,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-emoji-search", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96EmojiSearch() {
        FramedKeyboard {
            KeyboardScreen(
                state =
                    baseState {
                        emojiQuery = ""
                        emojiResults = emptyList()
                    },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-clipboard-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97ClipboardEmpty() {
        FramedKeyboard {
            KeyboardScreen(
                state =
                    baseState {
                        page = KeyboardPage.CLIPBOARD
                        clips = emptyList()
                    },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-clipboard-items", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98ClipboardItems() {
        FramedKeyboard {
            KeyboardScreen(
                state =
                    baseState {
                        page = KeyboardPage.CLIPBOARD
                        clips =
                            listOf(
                                ClipItem(id = 1L, text = "Meeting at 3 PM"),
                                ClipItem(id = 2L, text = "s3cr3t-pass", sensitive = true),
                                ClipItem(id = 3L, imagePath = "/preview/photo.png", mimeType = "image/png"),
                            )
                    },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-clipboard-revealed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99ClipboardRevealed() {
        FramedKeyboard {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 30.dp)) {
                    ClipboardStrip(
                        height = StripHeight,
                        item = ClipItem(id = 4L, text = "s3cr3t-pass", sensitive = true),
                        onOpen = {},
                        onPaste = {},
                        onDelete = {},
                        initialRevealed = true,
                    )
                    LettersPage(
                        state = baseState(),
                        actions = ImeActions.Noop,
                        keyHeight = 52.dp,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "990-voice-listening", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview990VoiceListening() {
        FramedKeyboard {
            KeyboardScreen(
                state = baseState { voice = VoiceState.Listening("") },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "991-voice-transcribing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview991VoiceTranscribing() {
        FramedKeyboard {
            KeyboardScreen(
                state = baseState { voice = VoiceState.Transcribing },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "992-voice-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview992VoiceUnavailable() {
        FramedKeyboard {
            KeyboardScreen(
                state = baseState { voice = VoiceState.Failed(VoiceFailure.UNAVAILABLE) },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "993-voice-permission-denied", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview993VoicePermissionDenied() {
        FramedKeyboard {
            KeyboardScreen(
                state = baseState { voice = VoiceState.Failed(VoiceFailure.PERMISSION_DENIED) },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "994-voice-permission-blocked", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview994VoicePermissionBlocked() {
        FramedKeyboard {
            KeyboardScreen(
                state = baseState { voice = VoiceState.Failed(VoiceFailure.PERMISSION_BLOCKED) },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "995-voice-network", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview995VoiceNetwork() {
        FramedKeyboard {
            KeyboardScreen(
                state = baseState { voice = VoiceState.Failed(VoiceFailure.NETWORK) },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "996-voice-no-speech", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview996VoiceNoSpeech() {
        FramedKeyboard {
            KeyboardScreen(
                state = baseState { voice = VoiceState.Failed(VoiceFailure.NO_SPEECH) },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "997-voice-busy", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview997VoiceBusy() {
        FramedKeyboard {
            KeyboardScreen(
                state = baseState { voice = VoiceState.Failed(VoiceFailure.BUSY) },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "998-voice-audio-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview998VoiceAudioError() {
        FramedKeyboard {
            KeyboardScreen(
                state = baseState { voice = VoiceState.Failed(VoiceFailure.AUDIO) },
                actions = ImeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999-voice-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999VoiceFailed() {
        FramedKeyboard {
            KeyboardScreen(
                state = baseState { voice = VoiceState.Failed(VoiceFailure.OTHER) },
                actions = ImeActions.Noop,
            )
        }
    }
}
