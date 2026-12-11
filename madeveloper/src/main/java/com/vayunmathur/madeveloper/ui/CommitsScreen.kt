package com.vayunmathur.madeveloper.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
        if (browser != null) {
            if (branch.isNotBlank() && browser.branch != branch) {
                viewModel.selectBranch(repoName, branch)
            } else if (browser.commits.isEmpty()) {
                viewModel.loadCommits(repoName, loadMore = false)
            }
        }
    }
    CommitsScreenContent(
        repoName = repoName,
        branch = branch,
        browser = browser,
        repoError = viewModel.state.repoError,
        onBack = onBack,
        onRefresh = { viewModel.loadCommits(repoName, loadMore = false) },
        onOpenCommit = onOpenCommit,
        onLoadMore = { viewModel.loadCommits(repoName, loadMore = true) },
    )
}
