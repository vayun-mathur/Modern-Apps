package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.madeveloper.domain.DevPresentation
import com.vayunmathur.madeveloper.platform.MaDevViewModel

/**
 * One commit's metadata. The JSON API has no diff endpoint, so this shows
 * subject, body, author and time, and links out to the git host instead of
 * inventing a diff view.
 */
@Composable
fun CommitScreen(repoName: String, sha: String, viewModel: MaDevViewModel, onBack: () -> Unit) {
    LaunchedEffect(repoName) { viewModel.loadRepo(repoName) }
    // The commit is identified by the route's sha alone; no VM selection state.
    val commit = viewModel.browser(repoName)?.commits?.firstOrNull { it.sha == sha }
    val now = remember { System.currentTimeMillis() }
    CommitScreenContent(repoName = repoName, sha = sha, commit = commit, nowMillis = now, onBack = onBack)
}
