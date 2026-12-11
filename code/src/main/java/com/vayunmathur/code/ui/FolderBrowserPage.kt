package com.vayunmathur.code.ui

import android.os.Environment
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.R
import com.vayunmathur.code.Route
import com.vayunmathur.code.data.FileFiles
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.openFolder
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * In-app folder picker. Android has no "pick a folder → get a path" system API once we work over
 * real [File] paths, so this drills through directories from external storage and lets the user
 * open the current one as the project root. Replaces the old SAF `OpenDocumentTree` launcher.
 *
 * Each directory level is its own [Route.FolderBrowser] entry (the files app's
 * `Route.Directory(path)` pattern), so Back — scaffold button, system gesture, and the
 * ".." row — pops exactly one level instead of exiting the picker from any depth.
 * FolderBrowser is a top-level destination pushed from the editor, not a component
 * hosted inside another destination, so the per-level stack is the app back stack
 * itself rather than a nested stack inside a host.
 */
@Composable
fun FolderBrowserPage(
    viewModel: EditorViewModel,
    backStack: NavBackStack<Route>,
    path: String,
) {
    val storageRoot = remember { Environment.getExternalStorageDirectory() }
    val currentDir = remember(path) { File(path) }
    var dirs by remember(path) { mutableStateOf<List<File>>(emptyList()) }

    LaunchedEffect(currentDir) {
        dirs =
            withContext(Dispatchers.IO) {
                FileFiles.listChildren(currentDir).filter { it.isDirectory }.map { it.file }
            }
    }

    AppScaffold(title = stringResource(R.string.open_folder), backStack = backStack) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            FolderBrowserContent(
                path = currentDir.absolutePath,
                dirNames = dirs.map { it.name },
                showParent = currentDir.absolutePath != storageRoot.absolutePath,
                onOpenCurrent = {
                    viewModel.openFolder(currentDir)
                    // Opening a folder exits the picker entirely, however deep
                    // the drill-down stack has grown.
                    backStack.reset(Route.Editor)
                },
                onParent = { backStack.pop() },
                onOpenDir = { name ->
                    backStack.add(Route.FolderBrowser(File(currentDir, name).absolutePath))
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
