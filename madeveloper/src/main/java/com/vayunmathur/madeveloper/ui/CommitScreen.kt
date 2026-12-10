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
fun CommitScreen(repoName: String, sha: String, viewModel: MaDevViewModel, onBack: () -> Unit) {
    LaunchedEffect(repoName) { viewModel.loadRepo(repoName) }
    // The commit is identified by the route's sha alone; no VM selection state.
    val commit = viewModel.browser(repoName)?.commits?.firstOrNull { it.sha == sha }
    val now = remember { System.currentTimeMillis() }
    CommitScreenContent(repoName = repoName, sha = sha, commit = commit, nowMillis = now, onBack = onBack)
}
