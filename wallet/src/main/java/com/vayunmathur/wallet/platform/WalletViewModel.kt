
package com.vayunmathur.wallet.platform

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.wallet.data.ImportResult
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.data.PkPassFiles
import com.vayunmathur.wallet.data.WalletRepository
import com.vayunmathur.wallet.domain.orderPasses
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
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _importRequests = MutableStateFlow<List<Uri>>(emptyList())
    val importRequests: StateFlow<List<Uri>> = _importRequests.asStateFlow()

    private val _openPassId = MutableStateFlow<String?>(null)
    val openPassId: StateFlow<String?> = _openPassId.asStateFlow()

    fun requestOpenPass(id: String) { if (id.isNotBlank()) _openPassId.value = id }
    fun consumeOpenPass() { _openPassId.value = null }

    private val _messages = MutableStateFlow<List<String>>(emptyList())
    val messages: StateFlow<List<String>> = _messages.asStateFlow()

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
            val result = withContext(Dispatchers.IO) { files.importFromUri(uri) }
            val message =
                when (result) {
                    is ImportResult.Success -> "Pass added: ${result.pass.description.ifBlank {
                        result.pass.organizationName
                    }}"
                    is ImportResult.Failure -> result.message
                }
            _messages.value = _messages.value + message
        }
    }

    fun consumeMessage(message: String) {
        _messages.value = _messages.value - message
    }

    fun deletePass(pass: Pass) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { files.deletePass(pass) }
            _messages.value = _messages.value + "Pass deleted."
        }
    }

    /** Share intent for the original .pkpass file, via the app FileProvider. */
    fun shareIntent(pass: Pass): Intent {
        val context = getApplication<Application>()
        val uri =
            FileProvider.getUriForFile(
                context,
                "com.vayunmathur.wallet.fileprovider",
                files.passFile(pass),
            )
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.apple.pkpass"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
