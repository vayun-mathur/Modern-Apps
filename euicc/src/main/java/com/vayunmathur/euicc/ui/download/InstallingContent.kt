package com.vayunmathur.euicc.ui.download

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.euicc.R
import com.vayunmathur.library.ui.IconSim
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.SetupScaffold
import kotlin.math.roundToInt

/**
 * The eUICC is being written to.
 *
 * No actions at all - not even cancel. Once the Bound Profile Package starts streaming
 * into the eUICC there is no safe way to stop it, and offering a button that cannot honour
 * what it promises is worse than offering none.
 *
 * [progress] is null until the native core reports segment progress, in which case the bar
 * is indeterminate.
 */
@Composable
fun InstallingContent(progress: Float?) {
    val progressDescription = if (progress == null) {
        stringResource(R.string.installing_title)
    } else {
        val percent = (progress.coerceIn(0f, 1f) * PERCENT_SCALE).roundToInt()
        stringResource(R.string.installing_progress_description, percent)
    }
    val progressModifier = Modifier
        .fillMaxWidth()
        .semantics {
            contentDescription = progressDescription
            liveRegion = LiveRegionMode.Polite
        }

    SetupScaffold(
        title = stringResource(R.string.installing_title),
        subtitle = stringResource(R.string.installing_text),
        icon = { IconSim() },
    ) {
        if (progress == null) {
            LinearProgressIndicator(modifier = progressModifier)
        } else {
            LinearProgressIndicator(progress = { progress }, modifier = progressModifier)
        }
    }
}

private const val PERCENT_SCALE = 100
