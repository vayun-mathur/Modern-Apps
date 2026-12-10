package com.vayunmathur.email.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.email.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.Text

/**
 * Startup loading destination (`Route.Loading`) for `:email`.
 *
 * Keeps the inbox chrome (drawer menu button, title, search action, filter bar,
 * compose FAB) visible while initial Room account and message data loads, with
 * the scaffold's top refresh indicator active and no premature empty state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmailLoadingScreen(
    title: String = stringResource(R.string.unified_inbox_label),
    onOpenDrawer: () -> Unit = {},
    onComposeClick: () -> Unit = {},
) {
    AppScaffold(
        title = {
            Text(
                title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            IconButton(onClick = onOpenDrawer) { IconMenu() }
        },
        actions = {
            IconButton(onClick = {}, enabled = false) { IconSearch() }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onComposeClick) { IconAdd() }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            Box(modifier = Modifier.fillMaxWidth().height(2.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = true,
                    onClick = {},
                    enabled = false,
                    label = { Text(stringResource(R.string.all)) },
                )
                FilterChip(
                    selected = false,
                    onClick = {},
                    enabled = false,
                    label = { Text(stringResource(R.string.unread)) },
                )
                FilterChip(
                    selected = false,
                    onClick = {},
                    enabled = false,
                    label = { Text(stringResource(R.string.attachments)) },
                )
            }
        }
    }
}
