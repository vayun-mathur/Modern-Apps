package com.vayunmathur.photos.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.photos.R
import com.vayunmathur.photos.Route
import com.vayunmathur.photos.platform.SecureFolderManager
import com.vayunmathur.photos.platform.SecureFolderViewModel
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private sealed interface VaultDecryptState {
    data object Loading : VaultDecryptState
    data class Ready(val file: File) : VaultDecryptState
    data object Failed : VaultDecryptState
}

/**
 * Binder for the full-screen vault viewer. Collects the [VaultPhoto] by id,
 * decrypts it to the app cache off the main thread, and renders
 * [VaultViewerScreen] once ready. The plaintext cache file is deleted when the
 * viewer leaves the composition.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultViewerPage(
    backStack: NavBackStack<Route>,
    vaultId: Long,
    password: String,
    secureFolderViewModel: SecureFolderViewModel,
) {
    val context = LocalContext.current
    val photos by secureFolderViewModel.photos.collectAsState()
    val photo = photos.firstOrNull { it.id == vaultId }

    val decryptFailedMessage = stringResource(R.string.vault_viewer_decrypt_failed)

    val decryptState by produceState<VaultDecryptState>(initialValue = VaultDecryptState.Loading, photo, password) {
        if (photo == null) {
            value = VaultDecryptState.Loading
            return@produceState
        }
        value = VaultDecryptState.Loading
        val manager = SecureFolderManager(context)
        val file = try {
            withContext(Dispatchers.IO) {
                manager.decryptToCacheFile(
                    photo.path,
                    password,
                    context.cacheDir,
                    isCancelled = { !coroutineContext.isActive },
                )
            }
        } catch (e: CancellationException) {
            // Viewer left composition mid-decrypt: ensure no plaintext file
            // written concurrently outlives onDispose.
            withContext(NonCancellable + Dispatchers.IO) {
                manager.clearViewerCache(context.cacheDir)
            }
            throw e
        }
        if (file != null) {
            value = VaultDecryptState.Ready(file)
        } else {
            value = VaultDecryptState.Failed
            AppMessages.show(decryptFailedMessage)
        }
    }

    val decryptedFile = (decryptState as? VaultDecryptState.Ready)?.file

    // Plaintext must not outlive the viewer: delete the decrypted file (and any
    // stale ones from a killed process) on dispose.
    DisposableEffect(photo?.path) {
        onDispose {
            decryptedFile?.delete()
            SecureFolderManager(context).clearViewerCache(context.cacheDir)
        }
    }

    if (photo == null) {
        AppScaffold(title = "", onNavigateBack = { backStack.pop() }) { padding ->
            EmptyState(
                title = stringResource(R.string.vault_viewer_not_found),
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
        return
    }

    when (val state = decryptState) {
        VaultDecryptState.Loading -> {
            // Viewer context without a scaffold: text affordance, no loading icon.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Loading…")
            }
        }
        VaultDecryptState.Failed -> {
            AppScaffold(title = "", onNavigateBack = { backStack.pop() }) { padding ->
                EmptyState(
                    title = decryptFailedMessage,
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
        is VaultDecryptState.Ready -> {
            VaultViewerScreen(
                fileName = photo.name,
                file = state.file,
                isVideo = photo.videoDuration != null,
                onBack = { backStack.pop() },
            )
        }
    }
}
