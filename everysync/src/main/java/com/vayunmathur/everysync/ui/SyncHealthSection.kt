package com.vayunmathur.everysync.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.everysync.R
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Sync-health banner: shown when the last sync aborted instead of merging.
 * The text is pre-mapped by `EverySyncViewModel.syncErrorText` (stable abort
 * codes to user-facing strings) — this composable never sees raw errors, key
 * material, or record contents.
 */
@Composable
fun SyncErrorBanner(errorText: String) {
    val contentColor = MaterialTheme.colorScheme.onErrorContainer
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                },
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = contentColor,
            ),
    ) {
        ListItem(
            leadingContent = {
                Box(Modifier.clearAndSetSemantics {}) {
                    IconWarning()
                }
            },
            headlineContent = { Text(errorText) },
            supportingContent = { Text(stringResource(R.string.sync_error_hint)) },
            colors =
                ListItemDefaults.colors(
                    containerColor = Color.Transparent,
                    leadingIconColor = contentColor,
                    headlineColor = contentColor,
                    supportingColor = contentColor,
                ),
        )
    }
}
