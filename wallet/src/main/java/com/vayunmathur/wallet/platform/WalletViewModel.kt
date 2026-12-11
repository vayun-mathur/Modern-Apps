package com.vayunmathur.wallet.platform

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.ImportResult
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.data.PkPassFiles
import com.vayunmathur.wallet.data.WalletRepository
import com.vayunmathur.wallet.domain.orderPasses
import com.vayunmathur.wallet.intents.LaunchIntentContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Holds stored passes (upcoming first), import requests, and share/delete actions. */
class WalletViewModel(
    app: Application,
    private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(app) {
    private val repository = WalletRepository.get(app)
    private val files = PkPassFiles(app, repository)

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * Flips true once Room emits the initial passes snapshot (even when empty),
     * so `Route.Loading` never resolves to a premature empty state.
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    val passes: StateFlow<List<Pass>> =
        repository
            .observePasses()
            .map { orderPasses(it, { p -> p.relevantDate }, { p -> p.expirationDate }, System.currentTimeMillis()) }
            .onEach { _hasLoaded.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    private val _importRequests = MutableStateFlow<List<Uri>>(emptyList())
    val importRequests: StateFlow<List<Uri>> = _importRequests.asStateFlow()

    val openPassId: StateFlow<String?> = savedStateHandle.getStateFlow(KEY_OPEN_PASS_ID, null)

    fun requestOpenPass(id: String) {
        if (id.isNotBlank()) savedStateHandle[KEY_OPEN_PASS_ID] = id
    }

    fun consumeOpenPass() {
        savedStateHandle[KEY_OPEN_PASS_ID] = null
    }

    /** Resolves a pending watch open-on-phone pass id once [hasLoaded] is true. */
    fun resolveOpenPass(
        hasLoaded: Boolean,
        passes: List<Pass>,
        onOpen: (String) -> Unit,
    ) {
        val target = openPassId.value ?: return
        if (!hasLoaded) return
        if (passes.any { it.id == target }) {
            onOpen(target)
        } else {
            AppMessages.show(getApplication<Application>().getString(R.string.pass_not_found))
        }
        consumeOpenPass()
    }

    fun passFlow(id: String) = repository.observePass(id)

    fun decodeFields(text: String) = repository.decodeFields(text)

    fun passFile(pass: Pass): File = files.passFile(pass)

    /** Queues an external VIEW/SEND/file-picker URI for import. */
    fun requestImport(uris: List<Uri>) {
        if (uris.isNotEmpty()) _importRequests.value = _importRequests.value + uris
    }

    fun consumeImport(uri: Uri) {
        _importRequests.value = _importRequests.value - uri
        viewModelScope.launch {
            val app = getApplication<Application>()
            val message =
                runCatching {
                    when (val result = withContext(Dispatchers.IO) { files.importFromUri(uri) }) {
                        is ImportResult.Success -> {
                            val label = result.pass.description.ifBlank { result.pass.organizationName }
                            app.getString(R.string.pass_added, label)
                        }
                        is ImportResult.Failure -> result.message
                    }
                }.getOrElse { e ->
                    if (e is CancellationException) throw e
                    Log.error(TAG, "unexpected failure importing pass", e)
                    app.getString(R.string.pass_import_failed)
                }
            AppMessages.show(message)
        }
    }

    fun deletePass(pass: Pass) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            runCatching {
                withContext(Dispatchers.IO) { files.deletePass(pass) }
            }.onSuccess {
                AppMessages.show(app.getString(R.string.pass_deleted))
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.error(TAG, "failed deleting pass ${pass.id}", e)
                AppMessages.show(app.getString(R.string.pass_delete_failed))
            }
        }
    }

    /** Shares the stored `.pkpass` file via [FileProvider] and [ExternalIntents]. */
    fun sharePass(
        context: Context,
        pass: Pass,
    ) {
        viewModelScope.launch {
            val uri =
                withContext(Dispatchers.IO) {
                    val file = files.passFile(pass)
                    if (!file.exists()) {
                        Log.status(TAG, "stored pass file missing for share: ${file.name}")
                        return@withContext null
                    }
                    try {
                        FileProvider.getUriForFile(context, LaunchIntentContract.FILE_PROVIDER_AUTHORITY, file)
                    } catch (e: IllegalArgumentException) {
                        Log.status(TAG, "failed resolving share URI for pass", e)
                        null
                    }
                }
            if (uri == null) {
                AppMessages.show(context.getString(R.string.pass_share_failed))
                return@launch
            }
            ExternalIntents.shareFile(
                context = context,
                uri = uri,
                mimeType = "application/vnd.apple.pkpass",
                chooserTitle = context.getString(R.string.pass_share),
            )
        }
    }

    /** Launches the system document picker for `.pkpass` files, guarding against missing handlers. */
    fun launchPassPicker(
        context: Context,
        launcher: ActivityResultLauncher<Array<String>>,
    ) {
        try {
            launcher.launch(arrayOf("application/vnd.apple.pkpass", "application/octet-stream", "*/*"))
        } catch (e: ActivityNotFoundException) {
            Log.status(TAG, "no document picker available for pass import", e)
            AppMessages.show(context.getString(R.string.pass_picker_unavailable))
        }
    }

    /** ViewModel constants. */
    companion object {
        private const val TAG = "WalletViewModel"
        private const val KEY_OPEN_PASS_ID = "open_pass_id"
        private const val STOP_TIMEOUT_MS = 5_000L
    }
}
