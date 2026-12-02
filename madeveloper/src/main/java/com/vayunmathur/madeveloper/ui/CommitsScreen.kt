package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.madeveloper.platform.MaDevViewModel

/** Paged commit list for one repository branch. */
@Composable
fun CommitsScreen(
    repoName: String,
    branch: String,
    viewModel: MaDevViewModel,
    onOpenCommit: (String) -> Unit,
    onBack: () -> Unit,
) {
    val browser = viewModel.browser(repoName)
    LaunchedEffect(repoName, branch, browser?.branch) {
        viewModel.loadRepo(repoName)
        if (browser != null && browser.commits.isEmpty()) viewModel.loadCommits(repoName, loadMore = false)
    }
    CommitsScreenContent(
        repoName = repoName, branch = branch, browser = browser,
        repoError = viewModel.state.repoError,
        onBack = onBack,
        onRefresh = { viewModel.loadCommits(repoName, loadMore = false) },
        onOpenCommit = onOpenCommit,
        onLoadMore = { viewModel.loadCommits(repoName, loadMore = true) },
    )
}
