package com.vayunmathur.madeveloper.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.vayunmathur.madeveloper.platform.MaDevViewModel

/**
 * One commit's metadata. The JSON API has no diff endpoint, so this shows
 * subject, body, author and time, and links out to the git host instead of
 * inventing a diff view.
 */
@Composable
fun CommitScreen(
    repoName: String,
    sha: String,
    viewModel: MaDevViewModel,
    branch: String = "",
    onBack: () -> Unit,
) {
    val browser = viewModel.browser(repoName)
    LaunchedEffect(repoName, branch, browser?.branch) {
        viewModel.loadRepo(repoName)
        if (browser != null && branch.isNotBlank() && browser.branch != branch) {
            viewModel.selectBranch(repoName, branch)
        }
    }
    // The commit is identified by the route's sha alone; no VM selection state.
    val commit = browser?.commits?.firstOrNull { it.sha == sha }
    val now = remember { System.currentTimeMillis() }
    CommitScreenContent(repoName = repoName, sha = sha, commit = commit, nowMillis = now, onBack = onBack)
}
