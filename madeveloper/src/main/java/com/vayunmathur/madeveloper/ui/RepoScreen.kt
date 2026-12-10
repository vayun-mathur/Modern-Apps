package com.vayunmathur.madeveloper.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.madeveloper.domain.TreeEntry
import com.vayunmathur.madeveloper.platform.MaDevViewModel

/** One repository: branch switching, recent commits and its file tree. */
@Composable
fun RepoScreen(
    repoName: String,
    viewModel: MaDevViewModel,
    onOpenFile: (String, String) -> Unit,
    onOpenCommits: (String) -> Unit,
    onOpenCommit: (String, String) -> Unit,
    onBack: () -> Unit,
) {
    val state = viewModel.state
    val browser = viewModel.browser(repoName)
    val repo = viewModel.repoByName(repoName)
    val context = LocalContext.current
    var entries by remember(repoName) { mutableStateOf<List<TreeEntry>>(emptyList()) }
    var treeError by remember(repoName) { mutableStateOf<String?>(null) }
    var treeLoading by remember(repoName) { mutableStateOf(false) }
    var treeRetry by remember(repoName) { mutableIntStateOf(0) }
    LaunchedEffect(repoName) { viewModel.loadRepo(repoName) }
    LaunchedEffect(repoName, browser?.branch, browser?.path, treeRetry) {
        val branch = browser?.branch ?: return@LaunchedEffect
        treeError = null
        treeLoading = true
        entries = runCatching { viewModel.tree(repoName, branch, browser.path) }
            .getOrElse { treeError = context.friendlyError(it); emptyList() }
        treeLoading = false
    }
    RepoScreenContent(
        repoName = repoName,
        state = state,
        browser = browser,
        repo = repo,
        entries = entries,
        treeError = treeError,
        treeLoading = treeLoading,
        onBack = onBack,
        onSelectBranch = { viewModel.selectBranch(repoName, it) },
        onNavigateTree = { viewModel.navigateTree(repoName, it) },
        onOpenFile = onOpenFile,
        onOpenCommits = onOpenCommits,
        onOpenCommit = onOpenCommit,
        onRetryRepo = { viewModel.loadRepo(repoName) },
        onRetryTree = { treeRetry++ },
    )
}
