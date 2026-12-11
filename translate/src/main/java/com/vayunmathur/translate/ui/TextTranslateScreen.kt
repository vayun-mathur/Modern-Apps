package com.vayunmathur.translate.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCamera
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconPhotoLibrary
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.library.ui.IconSwapLanguages
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.translate.R
import com.vayunmathur.translate.domain.Languages
import com.vayunmathur.translate.platform.MicState
import com.vayunmathur.translate.platform.TextTranslateActions
import com.vayunmathur.translate.platform.TextTranslateUiState
import com.vayunmathur.translate.platform.TranslatorLoadState

private val TEXT_SCREEN_MAX_WIDTH = 1040.dp

/**
 * The text translation screen, with no dependency on the ViewModel so it can be rendered
 * from a `@Preview` — see `src/screenshotTest`, which is where the store listing images
 * come from.
 */
@Composable
fun TextTranslateScreen(
    state: TextTranslateUiState,
    actions: TextTranslateActions,
) {
    val transcribingLabel = stringResource(R.string.transcribing)
    AppScaffold(
        title = stringResource(R.string.app_name),
        // Loading indication goes through the scaffold pull-to-refresh
        // contract, never a standalone spinner; pulling (or the Retry
        // action in the output card) re-attempts a failed load.
        isRefreshing = state.translatorLoadState == TranslatorLoadState.Loading,
        onRefresh = actions::retryTranslatorLoad,
        actions = {
            IconButton(onClick = actions::openHistory) {
                IconHistory()
            }
            IconButton(onClick = actions::openImage) {
                IconPhotoLibrary()
            }
            IconButton(onClick = actions::openCamera) {
                IconCamera()
            }
        },
        floatingActionButton = {
            // Idle → Mic (starts). Listening → Stop (ends capture). Transcribing → a status
            // indicator that ignores taps, so the user can't double-start or hit "busy".
            FloatingActionButton(
                onClick = actions::toggleMic,
                modifier =
                    if (state.micState == MicState.TRANSCRIBING) {
                        Modifier.semantics { contentDescription = transcribingLabel }
                    } else {
                        Modifier
                    },
                containerColor =
                    when (state.micState) {
                        MicState.LISTENING -> MaterialTheme.colorScheme.errorContainer
                        MicState.TRANSCRIBING -> MaterialTheme.colorScheme.surfaceVariant
                        MicState.IDLE -> MaterialTheme.colorScheme.primaryContainer
                    },
            ) {
                when (state.micState) {
                    MicState.LISTENING -> IconStop()
                    MicState.TRANSCRIBING -> Text("\u2026")
                    MicState.IDLE -> IconMic()
                }
            }
        },
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = TEXT_SCREEN_MAX_WIDTH,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LanguageBar(
                    sourceCode = state.sourceLang,
                    targetCode = state.targetLang,
                    onSource = { actions.openLanguagePicker(true) },
                    onTarget = { actions.openLanguagePicker(false) },
                    onSwap = actions::swap,
                )

                // On expanded widths and short landscape windows the source and
                // target panels sit side by side; compact portrait stays stacked.
                if (isExpandedWidth() || isCompactHeight()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            SourcePanel(
                                inputText = state.inputText,
                                micState = state.micState,
                                speechError = state.speechError,
                                onInput = actions::setInput,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            TextTranslateOutputCard(
                                translatorLoadState = state.translatorLoadState,
                                onRetryTranslatorLoad = actions::retryTranslatorLoad,
                                translationAvailable = state.translationAvailable,
                                isTranslating = state.isTranslating,
                                outputText = state.outputText,
                                isFavorite = state.isFavorite,
                                canSave = state.canSave,
                                onCopy = actions::copyOutput,
                                onSpeak = actions::speakOutput,
                                onToggleFavorite = actions::toggleFavorite,
                            )
                        }
                    }
                } else {
                    SourcePanel(
                        inputText = state.inputText,
                        micState = state.micState,
                        speechError = state.speechError,
                        onInput = actions::setInput,
                    )

                    TextTranslateOutputCard(
                        translatorLoadState = state.translatorLoadState,
                        onRetryTranslatorLoad = actions::retryTranslatorLoad,
                        translationAvailable = state.translationAvailable,
                        isTranslating = state.isTranslating,
                        outputText = state.outputText,
                        isFavorite = state.isFavorite,
                        canSave = state.canSave,
                        onCopy = actions::copyOutput,
                        onSpeak = actions::speakOutput,
                        onToggleFavorite = actions::toggleFavorite,
                    )
                }
            }
        }
    }
}

@Composable
private fun SourcePanel(
    inputText: String,
    micState: MicState,
    speechError: String?,
    onInput: (String) -> Unit,
) {
    OutlinedTextField(
        value = inputText,
        onValueChange = onInput,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp),
        label = {
            Text(
                stringResource(R.string.enter_text),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingIcon =
            if (inputText.isNotEmpty()) {
                {
                    IconButton(onClick = { onInput("") }) {
                        IconClear()
                    }
                }
            } else {
                null
            },
        minLines = 4,
    )

    val micStatus =
        when (micState) {
            MicState.LISTENING -> stringResource(R.string.listening)
            MicState.TRANSCRIBING -> stringResource(R.string.transcribing)
            MicState.IDLE -> null
        }
    micStatus?.let {
        Text(
            text = it,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    speechError?.let {
        Text(
            text = it,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun LanguageBar(
    sourceCode: String,
    targetCode: String,
    onSource: () -> Unit,
    onTarget: () -> Unit,
    onSwap: () -> Unit,
) {
    val sourceRole = stringResource(R.string.select_source_language)
    val targetRole = stringResource(R.string.select_target_language)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        TextButton(
            onClick = onSource,
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .semantics { stateDescription = sourceRole },
        ) {
            Text(
                text = Languages.displayName(sourceCode),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onSwap,
            // Nothing to swap into while the source is auto-detect.
            enabled = sourceCode != Languages.AUTO.code,
        ) {
            IconSwapLanguages()
        }
        TextButton(
            onClick = onTarget,
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .semantics { stateDescription = targetRole },
        ) {
            Text(
                text = Languages.displayName(targetCode),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
