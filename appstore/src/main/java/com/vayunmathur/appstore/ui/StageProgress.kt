package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.data.installer.InstallStage
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * The progress line for an in-flight install, or nothing when there isn't one.
 *
 * Download is determinate; verification and the PackageInstaller commit are not, and an
 * indeterminate bar is the honest way to say "still working, no idea how long".
 */
@Composable
fun StageProgress(stage: InstallStage?, modifier: Modifier = Modifier) {
    if (stage == null) return
    Column(modifier.fillMaxWidth()) {
        when (stage) {
            is InstallStage.Downloading -> LinearProgressIndicator(
                progress = { stage.fraction },
                modifier = Modifier.fillMaxWidth(),
            )
            is InstallStage.Failed -> Unit
            else -> LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Text(
            stageLabel(stage),
            style = MaterialTheme.typography.labelSmall,
            color = if (stage is InstallStage.Failed) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(top = 2.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
