package com.vayunmathur.madeveloper.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.madeveloper.domain.GitFile
import com.vayunmathur.madeveloper.platform.MaDevViewModel
import kotlinx.coroutines.CancellationException
import java.io.IOException

/** One source file with line numbers; binary and truncated files say so. */
@Composable
fun FileScreen(
    repoName: String,
    path: String,
    branch: String,
    viewModel: MaDevViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var file by remember(repoName, path, branch) { mutableStateOf<GitFile?>(null) }
    var error by remember(repoName, path, branch) { mutableStateOf<String?>(null) }
    var reloadTick by remember(repoName, path, branch) { mutableIntStateOf(0) }
    LaunchedEffect(repoName, path, branch, reloadTick) {
        error = null
        file =
            try {
                viewModel.file(repoName, branch, path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.status(TAG, "Failed to load file $repoName/$branch:$path", e)
                error = context.friendlyError(e)
                null
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "Malformed file payload for $repoName/$branch:$path", e)
                error = context.friendlyError(e)
                null
            }
    }
    FileScreenContent(
        repoName = repoName,
        path = path,
        branch = branch,
        file = file,
        error = error,
        onBack = onBack,
        onRetry = { reloadTick++ },
    )
}

private const val TAG = "FileScreen"
