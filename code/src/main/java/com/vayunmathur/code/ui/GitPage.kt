package com.vayunmathur.code.ui

import android.os.Environment
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.R
import com.vayunmathur.code.Route
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.clearDiffRows
import com.vayunmathur.code.platform.clearGitDiff
import com.vayunmathur.code.platform.clearGitMessage
import com.vayunmathur.code.platform.gitCheckout
import com.vayunmathur.code.platform.gitClone
import com.vayunmathur.code.platform.gitCommit
import com.vayunmathur.code.platform.gitInit
import com.vayunmathur.code.platform.gitPull
import com.vayunmathur.code.platform.gitPush
import com.vayunmathur.code.platform.gitStage
import com.vayunmathur.code.platform.gitUnstage
import com.vayunmathur.code.platform.loadGitDiff
import com.vayunmathur.code.platform.loadSideBySideDiff
import com.vayunmathur.code.platform.refreshGit
import com.vayunmathur.code.platform.setGitAuthorEmail
import com.vayunmathur.code.platform.setGitAuthorName
import com.vayunmathur.code.platform.setGitToken
import com.vayunmathur.code.platform.setGitUsername
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.util.NavBackStack
import java.io.File

/**
 * Source Control panel over the open project: branch switcher, staged/unstaged change lists with
 * per-file stage toggles, a commit box, pull/push, a unified diff view, plus init/clone and the
 * HTTPS + PAT credentials. All git work runs in the ViewModel off the main thread.
 * Creating a branch is a dialog route, pushed from the branch section.
 */
@Composable
fun GitPage(
    viewModel: EditorViewModel,
    backStack: NavBackStack<Route>,
) {
    LaunchedEffect(Unit) { viewModel.refreshGit() }

    AppScaffold(
        title = stringResource(R.string.source_control),
        backStack = backStack,
        isRefreshing = viewModel.gitBusy,
        onRefresh = { viewModel.refreshGit() },
        actions = {
            IconButton(onClick = { viewModel.refreshGit() }) { IconRefresh() }
        },
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            GitContent(
                values =
                    GitValues(
                        isRepo = viewModel.gitIsRepo,
                        busy = viewModel.gitBusy,
                        message = viewModel.gitMessage,
                        branch = viewModel.gitStatus?.branch.orEmpty(),
                        branches = viewModel.gitBranches.toList(),
                        staged = viewModel.gitStatus?.staged.orEmpty(),
                        unstaged = viewModel.gitStatus?.let { it.unstaged + it.untracked }.orEmpty(),
                        isClean = viewModel.gitStatus?.isClean ?: false,
                        username = viewModel.gitUsername,
                        token = viewModel.gitToken,
                        authorName = viewModel.gitAuthorName,
                        authorEmail = viewModel.gitAuthorEmail,
                    ),
                actions =
                    GitActions(
                        onClearMessage = { viewModel.clearGitMessage() },
                        onInit = { viewModel.gitInit() },
                        onClone = { url ->
                            cloneTargetFor(url)?.let { into -> viewModel.gitClone(url.trim(), into) }
                        },
                        onCheckout = { viewModel.gitCheckout(it) },
                        onNewBranch = { backStack.add(Route.NewBranchDialog) },
                        onPull = { viewModel.gitPull() },
                        onPush = { viewModel.gitPush() },
                        onCommit = { viewModel.gitCommit(it) },
                        onStage = { viewModel.gitStage(it) },
                        onUnstage = { viewModel.gitUnstage(it) },
                        onLoadDiff = { path, staged -> viewModel.loadGitDiff(path, staged) },
                        onLoadSideBySideDiff = { path, staged -> viewModel.loadSideBySideDiff(path, staged) },
                        onUsername = viewModel::setGitUsername,
                        onToken = viewModel::setGitToken,
                        onAuthorName = viewModel::setGitAuthorName,
                        onAuthorEmail = viewModel::setGitAuthorEmail,
                    ),
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    viewModel.gitDiff?.let { diff ->
        GitPageSection(diff = diff, onDismiss = { viewModel.clearGitDiff() })
    }

    viewModel.gitDiffRows?.let { rows ->
        SideBySideDiffDialog(rows = rows, onDismiss = { viewModel.clearDiffRows() })
    }
}

/** Clones into a sibling of the external storage root named after the repo in the URL. */
internal fun cloneTargetFor(url: String): File? {
    val name =
        url
            .trim()
            .trimEnd('/')
            .substringAfterLast('/')
            .removeSuffix(".git")
    if (isInvalidCloneDirName(name)) return null
    return File(Environment.getExternalStorageDirectory(), name)
}

private fun isInvalidCloneDirName(name: String): Boolean {
    val isDot = name == "." || name == ".."
    val hasUnsafeChar = name.contains('/') || name.contains('\\') || '\u0000' in name
    return name.isBlank() || isDot || hasUnsafeChar
}
