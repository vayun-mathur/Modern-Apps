package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconCode
import com.vayunmathur.library.ui.IconDescription
import com.vayunmathur.library.ui.IconFile
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.IconLink
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SelectDropdown
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.ui.friendlyErrorMessage
import com.vayunmathur.madeveloper.domain.DevPresentation
import com.vayunmathur.madeveloper.domain.FileKind
import com.vayunmathur.madeveloper.domain.TreeEntry
import com.vayunmathur.madeveloper.platform.MaDevUiState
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
    var entries by remember { mutableStateOf<List<TreeEntry>>(emptyList()) }
    var treeError by remember { mutableStateOf<String?>(null) }
    var treeLoading by remember { mutableStateOf(false) }
    var treeRetry by remember { mutableIntStateOf(0) }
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
