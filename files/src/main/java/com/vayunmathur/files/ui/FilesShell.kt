package com.vayunmathur.files.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vayunmathur.files.R
import com.vayunmathur.files.Route
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.FilesViewModel
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalDrawerSheet
import com.vayunmathur.library.ui.ModalNavigationDrawer
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.VerticalDivider
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberDrawerState
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import com.vayunmathur.library.ui.R as UiR

private const val TAG_SHELL = "FilesShell"
private val PERMANENT_DRAWER_WIDTH = 260.dp

/** True when [FilesShell] renders a permanent side drawer on expanded windows. */
internal val LocalPermanentDrawerVisible = compositionLocalOf { false }

/**
 * The chrome that is the same on every destination: the all-files permission gate and the
 * navigation drawer (permanent sidebar on expanded windows, modal drawer on compact/medium).
 * Dialogs are navigation destinations inside the nav host (see `filesDialogEntries`), so none
 * are rendered here.
 *
 * Wraps the nav host rather than living inside it, so the drawer is not rebuilt on every navigation
 * and stays open across one. [content] is handed the callback that opens it, because the drawer state
 * belongs here but the buttons that open it are on the individual screens.
 */
@Composable
fun FilesShell(
    viewModel: FilesViewModel,
    actions: FilesActions,
    activeRoute: Route? = null,
    content: @Composable (openDrawer: () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val isFilesGranted by viewModel.isFilesGranted.collectAsState()
    val settingsUnavailableMessage = stringResource(R.string.settings_unavailable)

    val filesLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            viewModel.refreshPermissions()
        }

    if (!isFilesGranted) {
        AllFilesPermissionGate(
            onRequestAccess = {
                val intent =
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                try {
                    filesLauncher.launch(intent)
                } catch (e: ActivityNotFoundException) {
                    Log.status(TAG_SHELL, "Package-scoped all-files settings unavailable", e)
                    try {
                        filesLauncher.launch(
                            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                        )
                    } catch (fallbackError: ActivityNotFoundException) {
                        Log.status(TAG_SHELL, "All-files settings unavailable", fallbackError)
                        AppMessages.show(settingsUnavailableMessage)
                    }
                }
            },
        )
    } else {
        val bookmarks by viewModel.bookmarks.collectAsState()
        val drawerState = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()

        // Exactly one collector for the system trash-consent dialogs, above the nav host:
        // both the directory delete flow and the trash screen emit into the same flow.
        val trashRequestFailedMessage = stringResource(R.string.trash_request_failed)
        val trashConsentLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
                viewModel.onTrashConsentResult(result.resultCode == Activity.RESULT_OK)
            }
        LaunchedEffect(Unit) {
            viewModel.trashConsentRequests.collect { pendingIntent ->
                try {
                    trashConsentLauncher.launch(
                        IntentSenderRequest.Builder(pendingIntent.intentSender).build(),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IntentSender.SendIntentException) {
                    Log.status(TAG_SHELL, "Failed to send trash consent intent", e)
                    viewModel.showMessage(trashRequestFailedMessage)
                } catch (e: ActivityNotFoundException) {
                    Log.status(TAG_SHELL, "Trash consent handler unavailable", e)
                    viewModel.showMessage(trashRequestFailedMessage)
                } catch (e: SecurityException) {
                    Log.status(TAG_SHELL, "Trash consent denied", e)
                    viewModel.showMessage(trashRequestFailedMessage)
                } catch (e: IllegalStateException) {
                    Log.status(TAG_SHELL, "Trash consent launcher unavailable", e)
                    viewModel.showMessage(trashRequestFailedMessage)
                }
            }
        }

        if (isExpandedWidth()) {
            Row(Modifier.fillMaxSize()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier =
                        Modifier
                            .width(PERMANENT_DRAWER_WIDTH)
                            .fillMaxHeight()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Vertical + WindowInsetsSides.Start,
                                ),
                            ),
                ) {
                    FilesDrawer(
                        bookmarks = bookmarks,
                        actions = actions,
                        closeDrawer = {},
                        activeRoute = activeRoute,
                    )
                }
                VerticalDivider(modifier = Modifier.fillMaxHeight())
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    CompositionLocalProvider(LocalPermanentDrawerVisible provides true) {
                        content {}
                    }
                }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet {
                        FilesDrawer(
                            bookmarks = bookmarks,
                            actions = actions,
                            closeDrawer = { scope.launch { drawerState.close() } },
                            activeRoute = activeRoute,
                        )
                    }
                },
            ) {
                content { scope.launch { drawerState.open() } }
            }
        }
    }
}

@Composable
private fun AllFilesPermissionGate(onRequestAccess: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(32.dp),
        ) {
            Text(
                stringResource(UiR.string.permission_purpose_all_files),
                textAlign = TextAlign.Center,
            )
            Button(onClick = onRequestAccess) {
                Text(stringResource(R.string.grant_all_files_access))
            }
        }
    }
}

/**
 * The "install unknown apps" settings screen for this package, so the user can grant Files
 * permission to install APKs. Scoped to our package via the `package:` URI.
 */
internal fun unknownAppSourcesSettings(context: Context): Intent =
    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }

internal fun fileAncestors(
    from: File?,
    upTo: File?,
): List<File> =
    buildList {
        var p = from
        while (p != null) {
            add(0, p)
            if (upTo != null && p.absolutePath == upTo.absolutePath) break
            p = p.parentFile
        }
    }

internal data class Crumb(
    val displayName: String,
    val realFile: File?,
    val zipInternalPath: String?, // non-null = zip mode crumb
)

fun dropTarget(
    onDragStateChange: (Boolean) -> Unit,
    onDrop: (List<File>) -> Unit,
) = object : DragAndDropTarget {
    override fun onDrop(event: DragAndDropEvent): Boolean {
        onDragStateChange(false)
        val clipData = event.toAndroidDragEvent().clipData ?: return false
        if (clipData.itemCount == 0) return false
        val files =
            (0 until clipData.itemCount).mapNotNull {
                val txt = clipData.getItemAt(it).text?.toString() ?: return@mapNotNull null
                val f = File(txt)
                if (f.exists()) f else null
            }
        if (files.isEmpty()) return false
        onDrop(files)
        return true
    }

    override fun onEntered(event: DragAndDropEvent) {
        onDragStateChange(true)
    }

    override fun onExited(event: DragAndDropEvent) {
        onDragStateChange(false)
    }

    override fun onEnded(event: DragAndDropEvent) {
        onDragStateChange(false)
    }
}
