package com.vayunmathur.euicc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.platform.EuiccScreenState
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconSim
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/**
 * Detail-pane placeholder shown beside [EuiccHomeScreen] on medium and expanded
 * windows before the user picks a profile or Device Info.
 */
@Composable
fun EuiccDetailPlaceholder(
    state: EuiccScreenState,
    onAddSim: () -> Unit,
    onDeviceInfo: () -> Unit,
) {
    Surface(modifier = Modifier.fillMaxSize()) {
        DesktopMaxWidthContainer(contentAlignment = Alignment.Center) {
            Column(
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .padding(Spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                IconSim()
                Text(
                    text = stringResource(R.string.select_profile_title),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.select_profile_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(onClick = onAddSim, enabled = !state.loading) {
                        Text(stringResource(R.string.add_profile_title))
                    }
                    TextButton(onClick = onDeviceInfo) {
                        Text(stringResource(R.string.device_info_title))
                    }
                }
            }
        }
    }
}
