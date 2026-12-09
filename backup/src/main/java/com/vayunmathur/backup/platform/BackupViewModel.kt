package com.vayunmathur.backup.platform

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.backup.data.BackendType
import com.vayunmathur.backup.data.BackupConfig
import com.vayunmathur.backup.data.BackupSettings
import com.vayunmathur.backup.data.backend.BackendFactory
import com.vayunmathur.backup.data.backend.BackupRepository
import com.vayunmathur.backup.data.files.FileBackupManager
import com.vayunmathur.backup.domain.crypto.Bip39
import com.vayunmathur.backup.domain.crypto.Crypto
import com.vayunmathur.backup.platform.crypto.KeyManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Aggregate UI state for the Backup app. */
data class BackupUiState(
    val loading: Boolean = false,
    val settings: BackupSettings = BackupSettings(),
    val hasKey: Boolean = false,
    /** A freshly generated recovery code awaiting user confirmation. */
    val generatedCode: List<String> = emptyList(),
    val message: String? = null,
    val error: String? = null,
    val busy: Boolean = false,
) {
    val onboarded: Boolean get() = hasKey && settings.isConfigured
}

/** ViewModel holding backup configuration, key state and one-shot UI messages. */
class BackupViewModel(app: Application) : AndroidViewModel(app) {
    private val config = BackupConfig(app)
    private val keyManager = KeyManager(app)

    var state by mutableStateOf(BackupUiState(hasKey = keyManager.hasMasterKey()))
        private set

    init {
        config.settings
            .onEach { state = state.copy(settings = it) }
            .launchIn(viewModelScope)
    }

    // --- Recovery code ---

    fun generateRecoveryCode() {
        state = state.copy(generatedCode = Bip39.generate(), error = null, message = null)
    }

    /** Confirms the generated code (or a re-typed one) and derives + stores the master key. */
    fun confirmNewCode(words: List<String>) = storeCode(words, "Recovery code saved. Backups are now encrypted.")

    /** Restores a master key from an existing 12-word code. */
    fun restoreWithCode(words: List<String>) =
        storeCode(words, "Recovery code accepted. You can now restore your backups.")

    private fun storeCode(words: List<String>, successMessage: String) {
        val cleaned = words.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
        if (!Bip39.isValid(cleaned)) {
            state = state.copy(error = "That is not a valid 12-word recovery code.")
            return
        }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { keyManager.storeSeed(Bip39.mnemonicToSeed(cleaned)) }
            }
            outcome.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            state = outcome.fold(
                onSuccess = {
                    state.copy(hasKey = true, generatedCode = emptyList(), error = null, message = successMessage)
                },
                onFailure = {
                    state.copy(error = it.message ?: "Could not save recovery code.", message = null)
                },
            )
        }
    }

    // --- Backend selection ---

    fun setSafBackend(treeUri: String) {
        viewModelScope.launch {
            config.setSafBackend(treeUri)
            if (config.settings.first().fileBackupEnabled) {
                FileBackupWorker.schedule(getApplication(), BackendType.SAF)
            }
            state = state.copy(message = "Backup folder selected.", error = null)
        }
    }

    fun setWebDavBackend(url: String, user: String, password: String) {
        if (url.isBlank()) {
            state = state.copy(error = "Enter a WebDAV URL.")
            return
        }
        viewModelScope.launch {
            config.setWebDavBackend(url.trim(), user.trim(), password)
            if (config.settings.first().fileBackupEnabled) {
                FileBackupWorker.schedule(getApplication(), BackendType.WEBDAV)
            }
            state = state.copy(message = "WebDAV destination saved.", error = null)
        }
    }

    fun setAppBackupEnabled(enabled: Boolean) {
        viewModelScope.launch { config.setAppBackupEnabled(enabled) }
    }

    fun setFileBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            config.setFileBackupEnabled(enabled)
            if (enabled) {
                val backendType = config.settings.first().backendType
                FileBackupWorker.schedule(getApplication(), backendType)
            } else {
                FileBackupWorker.cancel(getApplication())
            }
        }
    }

    fun onFolderPicked(uri: Uri) {
        val granted = runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        if (granted.isSuccess) {
            setSafBackend(uri.toString())
        } else {
            state = state.copy(
                error = "Selected folder does not grant persistent read/write access.",
                message = null,
            )
        }
    }

    fun onMediaPermissionsResult(grants: Map<String, Boolean>) {
        if (hasAnyMediaPermission(grants)) {
            backupFilesNow()
        } else {
            state = state.copy(
                error = "Media access permission is required to back up files.",
                message = null,
            )
        }
    }

    private fun hasAnyMediaPermission(grants: Map<String, Boolean>): Boolean {
        if (grants.values.any { it }) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return ContextCompat.checkSelfPermission(
                getApplication(),
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return false
    }

    // --- File/media backup + restore ---

    fun backupFilesNow() = withRepo("Backing up files…") { repo ->
        val count = FileBackupManager(getApplication(), repo).backupAll()
        config.setLastRun(System.currentTimeMillis())
        "Backed up $count files."
    }

    fun restoreFilesNow() = withRepo("Restoring files…") { repo ->
        val count = FileBackupManager(getApplication(), repo).restoreAll()
        "Restored $count files to the app's storage folder."
    }

    private fun withRepo(busyMessage: String, block: suspend (BackupRepository) -> String) {
        if (state.busy) return
        state = state.copy(busy = true, error = null, message = busyMessage)
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val settings = config.settings.first()
                    val backend = BackendFactory.create(getApplication(), settings)
                        ?: error("No backup destination configured.")
                    if (!keyManager.hasMasterKey()) error("No recovery code set.")
                    block(BackupRepository(backend, Crypto(keyManager.getMasterKey())))
                }
            }
            outcome.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            state = outcome.fold(
                onSuccess = { state.copy(busy = false, message = it, error = null) },
                onFailure = { state.copy(busy = false, message = null, error = it.message ?: "Operation failed") },
            )
        }
    }

    fun dismissMessages() {
        state = state.copy(message = null, error = null)
    }

    /** SDK-scoped media permission sets for [BackupViewModel]. */
    companion object {
        fun mediaPermissionsForSdk(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                arrayOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_AUDIO,
                )
            } else {
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
    }
}
