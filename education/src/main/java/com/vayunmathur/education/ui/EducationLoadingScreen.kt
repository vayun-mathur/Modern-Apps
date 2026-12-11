package com.vayunmathur.education.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.education.R
import com.vayunmathur.library.ui.DetailLazyColumn
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconEmojiEvents
import com.vayunmathur.library.ui.IconSettings

/**
 * Startup loading screen for `Route.Loading`: keeps the home top app bar and
 * action icons visible (disabled until learner state and parent PIN status
 * load) with the scaffold's refresh indicator over a clean empty body,
 * omitting empty-catalog copy and zeroed streak/star chips.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EducationLoadingScreen() {
    DetailLazyColumn(
        title = stringResource(R.string.learn),
        actions = {
            IconButton(onClick = {}, enabled = false) {
                IconEmojiEvents()
            }
            IconButton(onClick = {}, enabled = false) {
                IconSettings()
            }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) {}
}
