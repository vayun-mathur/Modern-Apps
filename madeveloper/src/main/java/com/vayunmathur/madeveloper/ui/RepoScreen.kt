package com.vayunmathur.madeveloper.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.madeveloper.domain.TreeEntry
import com.vayunmathur.madeveloper.platform.MaDevViewModel
import kotlinx.coroutines.CancellationException
import java.io.IOException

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
    var savedBranch by rememberSaveable(repoName) { mutableStateOf<String?>(null) }
    var savedPath by rememberSaveable(repoName) { mutableStateOf<String?>(null) }
    var restored by remember(repoName) { mutableStateOf(false) }
    var entries by remember(repoName) { mutableStateOf<List<TreeEntry>>(emptyList()) }
    var treeError by remember(repoName) { mutableStateOf<String?>(null) }
    var treeLoading by remember(repoName) { mutableStateOf(false) }
    var treeRetry by remember(repoName) { mutableIntStateOf(0) }
    LaunchedEffect(repoName) { viewModel.loadRepo(repoName) }
    LaunchedEffect(repoName, browser != null) {
        val loaded = browser ?: return@LaunchedEffect
        if (restored) return@LaunchedEffect
        restored = true
        val targetBranch = savedBranch
        if (targetBranch != null &&
            targetBranch != loaded.branch &&
            loaded.branches.any { it.name == targetBranch }
        ) {
            viewModel.selectBranch(repoName, targetBranch)
        }
        val targetPath = savedPath
        if (!targetPath.isNullOrEmpty() && loaded.path.isEmpty()) {
            viewModel.navigateTree(repoName, targetPath)
        }
    }
    LaunchedEffect(repoName, browser?.branch, browser?.path, treeRetry) {
        val branch = browser?.branch ?: return@LaunchedEffect
        treeError = null
        treeLoading = true
        entries =
            try {
                viewModel.tree(repoName, branch, browser.path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.status(TAG, "Failed to load tree $repoName/$branch:${browser.path}", e)
                treeError = context.friendlyError(e)
                emptyList()
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "Malformed tree payload for $repoName/$branch:${browser.path}", e)
                treeError = context.friendlyError(e)
                emptyList()
            } finally {
                treeLoading = false
            }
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
        onSelectBranch = { branch ->
            savedBranch = branch
            savedPath = ""
            viewModel.selectBranch(repoName, branch)
        },
        onNavigateTree = { path ->
            savedPath = path
            viewModel.navigateTree(repoName, path)
        },
        onOpenFile = onOpenFile,
        onOpenCommits = onOpenCommits,
        onOpenCommit = onOpenCommit,
        onRetryRepo = { viewModel.loadRepo(repoName) },
        onRetryTree = { treeRetry++ },
    )
}

private const val TAG = "RepoScreen"
