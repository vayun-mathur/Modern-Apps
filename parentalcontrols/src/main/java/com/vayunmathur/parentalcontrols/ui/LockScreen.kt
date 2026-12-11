package com.vayunmathur.parentalcontrols.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.platform.Enforcer

/** Actions a restriction lock screen offers. */
data class LockActions(
    val onAskParent: () -> Unit,
    val onClose: () -> Unit,
)

/**
 * The full-screen reason shown for a blocked app.
 *
 * One screen serves all five restriction types; [reason] picks the title, explanation and
 * whether bonus time can be requested (daily and per-app limits only - bedtime, downtime and
 * school time end on their own schedule, so extra minutes would be meaningless).
 */
@Composable
fun LockScreen(
    reason: Enforcer.BlockReason,
    appLabel: String?,
    actions: LockActions,
) {
    val title =
        when (reason) {
            Enforcer.BlockReason.Bedtime -> stringResource(R.string.lock_bedtime_title)
            Enforcer.BlockReason.Downtime -> stringResource(R.string.lock_downtime_title)
            Enforcer.BlockReason.SchoolTime -> stringResource(R.string.lock_school_title)
            Enforcer.BlockReason.DailyLimit -> stringResource(R.string.lock_daily_title)
            Enforcer.BlockReason.AppLimit -> stringResource(R.string.lock_applimit_title)
        }
    val hint =
        when (reason) {
            Enforcer.BlockReason.Bedtime -> stringResource(R.string.lock_bedtime_hint)
            Enforcer.BlockReason.Downtime -> stringResource(R.string.lock_downtime_hint)
            Enforcer.BlockReason.SchoolTime -> stringResource(R.string.lock_school_hint)
            Enforcer.BlockReason.DailyLimit -> stringResource(R.string.lock_daily_hint)
            Enforcer.BlockReason.AppLimit -> stringResource(R.string.lock_applimit_hint)
        }
    val bonusable =
        reason == Enforcer.BlockReason.DailyLimit || reason == Enforcer.BlockReason.AppLimit

    AppScaffold(
        title = title,
    ) { pad ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(pad),
            maxWidth = LOCK_SURFACE_MAX_WIDTH,
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                if (appLabel != null) {
                    Text(
                        appLabel,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                Text(
                    hint,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
                if (bonusable) {
                    Button(
                        onClick = actions.onAskParent,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.lock_ask_parent))
                    }
                    TextButton(
                        onClick = actions.onClose,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.lock_close))
                    }
                } else {
                    Button(
                        onClick = actions.onClose,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.lock_close))
                    }
                }
            }
        }
    }
}

private val LOCK_SURFACE_MAX_WIDTH = 480.dp
