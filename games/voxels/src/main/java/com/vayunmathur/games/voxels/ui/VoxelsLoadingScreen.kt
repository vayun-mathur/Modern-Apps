package com.vayunmathur.games.voxels.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.voxels.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text

/**
 * Startup loading screen for `Route.Loading`: keeps the Voxels menu header and
 * primary world actions visible inside `AppScaffold(isRefreshing = true,
 * refreshEnabled = false)` while saved worlds load from disk, leaving the
 * content area clean with no empty-state text or skeleton placeholders.
 */
@Composable
fun VoxelsLoadingScreen(
    isOnline: Boolean,
    onCreate: () -> Unit,
    onHostOnline: () -> Unit,
) {
    AppScaffold(
        topBar = {},
        isRefreshing = true,
        refreshEnabled = false,
    ) { pad ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(pad)) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    stringResource(R.string.select_a_world),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(20.dp))
                Box(Modifier.fillMaxWidth().weight(1f))
                Spacer(Modifier.height(16.dp))
                Row(
                    Modifier.fillMaxWidth().widthIn(max = 560.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(onClick = onCreate, modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.create_new_world),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = onHostOnline,
                        enabled = isOnline,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            stringResource(R.string.host_online_world),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
