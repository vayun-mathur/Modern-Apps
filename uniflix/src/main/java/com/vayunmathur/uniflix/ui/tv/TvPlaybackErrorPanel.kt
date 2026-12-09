package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.uniflix.R
import com.vayunmathur.library.ui.R as UiR

/**
 * Playback-failure panel: provider-actionable error text under a short title,
 * with a Retry that resumes from the pre-failure position. Rendered instead of
 * the transport overlay. The error text scrolls inside a bounded region so
 * Retry stays fixed and reachable however long the text is.
 */
@Composable
internal fun TvPlaybackErrorPanel(
    error: String,
    onRetry: () -> Unit,
    retryEnabled: Boolean = true,
) {
    val retryFocus = remember { FocusRequester() }
    TvInitialFocus(retryFocus, key = error)
    Box(
        Modifier
            .fillMaxSize()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 640.dp)
                .padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.playback_failed),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            Box(
                Modifier
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            TvButton(
                text = stringResource(UiR.string.retry),
                onClick = onRetry,
                primary = true,
                enabled = retryEnabled,
                modifier = Modifier.focusRequester(retryFocus).padding(top = 12.dp),
            )
        }
    }
}
