package com.vayunmathur.everysync.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.everysync.R
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconProvider

/**
 * Empty detail pane shown beside [AccountsScreen] on medium and expanded
 * windows when no account is selected yet.
 */
@Composable
fun AccountDetailPlaceholder(modifier: Modifier = Modifier) {
    DesktopMaxWidthContainer(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        EmptyState(
            title = stringResource(R.string.select_account_prompt),
            icon = { IconProvider() },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
