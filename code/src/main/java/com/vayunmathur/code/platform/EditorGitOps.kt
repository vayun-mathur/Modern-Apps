package com.vayunmathur.code.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.code.R
import com.vayunmathur.code.data.GitRepo
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.errors.GitAPIException
import org.eclipse.jgit.api.errors.JGitInternalException
import java.io.File
import java.io.IOException

private const val GIT_OPS_TAG = "EditorGitOps"
internal const val GIT_LOG_LIMIT = 30

private inline fun <T> runGitChecked(
    action: String,
    onFailure: (Throwable) -> Unit,
    block: () -> T,
): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: GitAPIException) {
        Log.error(GIT_OPS_TAG, "Git $action failed", e)
        onFailure(e)
        null
    } catch (e: JGitInternalException) {
        Log.error(GIT_OPS_TAG, "JGit internal error during $action", e)
        onFailure(e)
        null
    } catch (e: IOException) {
        Log.error(GIT_OPS_TAG, "IO error during git $action", e)
        onFailure(e)
        null
    } catch (e: IllegalStateException) {
        Log.error(GIT_OPS_TAG, "Illegal state during git $action", e)
        onFailure(e)
        null
    } catch (e: IllegalArgumentException) {
        Log.error(GIT_OPS_TAG, "Invalid argument during git $action", e)
        onFailure(e)
        null
    }

/** Re-reads repo status, log and branches for the open folder (no-op if none is open). */
fun EditorViewModel.refreshGit() {
    val dir = rootDir
    if (dir == null) {
        gitIsRepo = false
        gitStatus = null
        gitLog.clear()
        gitBranches.clear()
        return
    }
    viewModelScope.launch {
        val isRepo = withContext(Dispatchers.IO) { GitRepo.isRepo(dir) }
        if (rootDir != dir) return@launch
        gitIsRepo = isRepo
        if (isRepo) {
            runGitChecked(
                action = "refresh",
                onFailure = { e ->
                    if (rootDir == dir) gitMessage = e.message ?: e.toString()
                },
            ) {
                loadGitState(dir)
            }
        } else {
            gitStatus = null
            gitLog.clear()
            gitBranches.clear()
        }
    }
}

internal suspend fun EditorViewModel.loadGitState(dir: File) {
    val status = withContext(Dispatchers.IO) { GitRepo.status(dir) }
    val log = withContext(Dispatchers.IO) { GitRepo.log(dir, GIT_LOG_LIMIT) }
    val branches = withContext(Dispatchers.IO) { GitRepo.branches(dir) }
    if (rootDir != dir) return
    gitStatus = status
    gitLog.clear()
    gitLog.addAll(log)
    gitBranches.clear()
    gitBranches.addAll(branches)
}

/** Runs a git mutation off-main, surfacing failures in [EditorViewModel.gitMessage], then refreshes status. */
internal fun EditorViewModel.gitOp(block: suspend (File) -> Unit) {
    val dir = rootDir ?: return
    viewModelScope.launch {
        gitBusy = true
        gitMessage = null
        try {
            runGitChecked(
                action = "operation",
                onFailure = { e ->
                    val msg = e.message ?: e.toString()
                    gitMessage = msg
                    AppMessages.show(msg)
                },
            ) {
                withContext(Dispatchers.IO) { block(dir) }
            }
            val isRepo = withContext(Dispatchers.IO) { GitRepo.isRepo(dir) }
            if (rootDir == dir) {
                gitIsRepo = isRepo
                if (isRepo) {
                    runGitChecked(
                        action = "status refresh",
                        onFailure = { e ->
                            if (gitMessage == null) gitMessage = e.message ?: e.toString()
                        },
                    ) {
                        loadGitState(dir)
                    }
                }
            }
        } finally {
            gitBusy = false
        }
        checkExternalChanges()
    }
}

fun EditorViewModel.gitInit() = gitOp { GitRepo.init(it) }

fun EditorViewModel.gitStage(path: String) = gitOp { GitRepo.stage(it, path) }

fun EditorViewModel.gitUnstage(path: String) = gitOp { GitRepo.unstage(it, path) }

fun EditorViewModel.gitPull() = gitOp { GitRepo.pull(it, gitUsername, gitToken) }

fun EditorViewModel.gitPush() = gitOp { GitRepo.push(it, gitUsername, gitToken) }

fun EditorViewModel.gitCheckout(name: String) = gitOp { GitRepo.checkout(it, name) }

fun EditorViewModel.gitCreateBranch(name: String) =
    gitOp {
        GitRepo.createBranch(it, name)
        GitRepo.checkout(it, name)
    }

fun EditorViewModel.gitCommit(message: String) =
    gitOp { dir ->
        val name = gitAuthorName.ifBlank { "Code" }
        val email = gitAuthorEmail.ifBlank { "code@localhost" }
        GitRepo.commit(dir, message, name, email)
    }

/** Clones [url] into [into] and, on success, opens it as the project. */
fun EditorViewModel.gitClone(
    url: String,
    into: File,
) {
    viewModelScope.launch {
        gitBusy = true
        gitMessage = null
        var succeeded = false
        try {
            val done =
                runGitChecked(
                    action = "clone",
                    onFailure = { e ->
                        val msg = e.message ?: e.toString()
                        gitMessage = msg
                        AppMessages.show(msg)
                    },
                ) {
                    withContext(Dispatchers.IO) { GitRepo.clone(url, into, gitUsername, gitToken) }
                    true
                }
            succeeded = done == true
        } finally {
            gitBusy = false
        }
        if (succeeded) openFolder(into)
    }
}

fun EditorViewModel.loadGitDiff(
    path: String,
    staged: Boolean,
) {
    val dir = rootDir ?: return
    viewModelScope.launch {
        val diff =
            runGitChecked(
                action = "diff",
                onFailure = { AppMessages.show(context.getString(R.string.error_git_diff)) },
            ) {
                withContext(Dispatchers.IO) { GitRepo.diff(dir, path, staged) }
            }
        if (diff != null) gitDiff = diff
    }
}

/** Loads the side-by-side (aligned rows) diff for [path] into [EditorViewModel.gitDiffRows]. */
fun EditorViewModel.loadSideBySideDiff(
    path: String,
    staged: Boolean,
) {
    val dir = rootDir ?: return
    viewModelScope.launch {
        val rows =
            runGitChecked(
                action = "side-by-side diff",
                onFailure = { AppMessages.show(context.getString(R.string.error_git_diff)) },
            ) {
                withContext(Dispatchers.IO) { GitRepo.structuredDiff(dir, path, staged) }
            }
        if (rows != null) gitDiffRows = rows
    }
}

fun EditorViewModel.clearDiffRows() {
    gitDiffRows = null
}

fun EditorViewModel.clearGitDiff() {
    gitDiff = null
}

fun EditorViewModel.clearGitMessage() {
    gitMessage = null
}

fun EditorViewModel.setGitUsername(value: String) {
    gitUsernameState.value = value
    viewModelScope.launch { prefs.setGitUsername(value) }
}

fun EditorViewModel.setGitToken(value: String) {
    gitTokenState.value = value
    viewModelScope.launch { prefs.setGitToken(value) }
}

fun EditorViewModel.setGitAuthorName(value: String) {
    gitAuthorNameState.value = value
    viewModelScope.launch { prefs.setGitAuthorName(value) }
}

fun EditorViewModel.setGitAuthorEmail(value: String) {
    gitAuthorEmailState.value = value
    viewModelScope.launch { prefs.setGitAuthorEmail(value) }
}
