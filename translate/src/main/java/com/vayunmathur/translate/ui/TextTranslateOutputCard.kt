package com.vayunmathur.translate.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconFavorite
import com.vayunmathur.library.ui.IconFavoriteBorder
import com.vayunmathur.library.ui.IconSpeak
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.translate.R
import com.vayunmathur.translate.platform.TranslatorLoadState

/** Translation result card for [TextTranslateScreen], with load/error states and output actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TextTranslateOutputCard(
    translatorLoadState: TranslatorLoadState,
    onRetryTranslatorLoad: () -> Unit,
    translationAvailable: Boolean,
    isTranslating: Boolean,
    outputText: String,
    isFavorite: Boolean,
    canSave: Boolean,
    onCopy: () -> Unit,
    onSpeak: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!translationAvailable) {
                // Loading is transient (an attempt is running; the scaffold
                // shows its pull-to-refresh indicator). Failed is terminal:
                // a visible error with retry, never an endless loading label.
                // This branch is reachable — the ViewModel is created before
                // the download gate passes, and a native session can fail.
                if (translatorLoadState == TranslatorLoadState.Failed) {
                    Text(
                        stringResource(R.string.translator_load_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = onRetryTranslatorLoad) {
                        Text(stringResource(R.string.retry_translator_load))
                    }
                } else {
                    Text(
                        stringResource(R.string.loading_translator),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@Column
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.translation),
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isTranslating) {
                    Spacer(Modifier.width(8.dp))
                    Text("\u2026")
                }
            }

            if (outputText.isBlank()) {
                Text(
                    text = stringResource(R.string.translation_placeholder),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                SelectionContainer {
                    Text(
                        text = outputText,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(onClick = onCopy, enabled = outputText.isNotBlank()) {
                    IconCopy(Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.copy),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(onClick = onSpeak, enabled = outputText.isNotBlank()) {
                    IconSpeak(Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.speak),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(onClick = onToggleFavorite, enabled = canSave) {
                    if (isFavorite) {
                        IconFavorite(
                            Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        IconFavoriteBorder(
                            Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(
                            if (isFavorite) R.string.saved else R.string.save,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
