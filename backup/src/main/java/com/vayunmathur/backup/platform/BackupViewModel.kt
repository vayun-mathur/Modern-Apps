package com.vayunmathur.backup.platform

import android.Manifest
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.backup.R
import com.vayunmathur.backup.data.BackendType
import com.vayunmathur.backup.data.BackupConfig
import com.vayunmathur.backup.data.BackupSettings
import com.vayunmathur.backup.data.backend.BackendFactory
import com.vayunmathur.backup.data.backend.BackupRepository
import com.vayunmathur.backup.data.files.FileBackupManager
import com.vayunmathur.backup.domain.crypto.Bip39
import com.vayunmathur.backup.domain.crypto.Crypto
import com.vayunmathur.backup.platform.crypto.KeyManager
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Aggregate UI state for the Backup app. */
data class BackupUiState(
    val loading: Boolean = false,
    val hasLoaded: Boolean = false,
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
class BackupViewModel internal constructor(
    app: Application,
    private val savedStateHandle: SavedStateHandle?,
    private val probeMasterKey: (suspend () -> Boolean)?,
    private val initialSettingsFlow: Flow<BackupSettings>?,
    private val warmUpBip39: () -> Unit,
) : AndroidViewModel(app) {
    @JvmOverloads
    constructor(
        app: Application,
        savedStateHandle: SavedStateHandle? = null,
    ) : this(
        app = app,
        savedStateHandle = savedStateHandle,
        probeMasterKey = null,
        initialSettingsFlow = null,
        warmUpBip39 = Bip39::warmUp,
    )

    private val config = BackupConfig(app)
    private val keyManager = KeyManager(app)

    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once initial keystore and DataStore config state have loaded. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    var state by mutableStateOf(
        BackupUiState(
            generatedCode = savedStateHandle?.get<ArrayList<String>>(KEY_GENERATED_CODE).orEmpty(),
        ),
    )
        private set

    init {
        viewModelScope.launch {
            val settingsSource = initialSettingsFlow ?: config.settings
            val (storedKey, initialSettings) =
                coroutineScope {
                    val keyDeferred =
                        async {
                            runIo { probeMasterKey?.invoke() ?: keyManager.hasMasterKey() }
                                .onFailure { err ->
                                    Log.error(TAG, "failed to probe master key during startup", err)
                                }.getOrDefault(false)
                        }
                    val settingsDeferred = async { settingsSource.first() }
                    keyDeferred.await() to settingsDeferred.await()
                }
            state =
                state.copy(
                    settings = initialSettings,
                    hasKey = state.hasKey || storedKey,
                    hasLoaded = true,
                )
            _hasLoaded.value = true
            if (!state.hasKey) {
                launch(Dispatchers.IO) { warmUpBip39() }
            }
            settingsSource.collect { settings ->
                if (settings != state.settings) {
                    state = state.copy(settings = settings)
                }
            }
        }
    }

    // --- Recovery code ---

    fun generateRecoveryCode() {
        val code = Bip39.generate()
        savedStateHandle?.set(KEY_GENERATED_CODE, ArrayList(code))
        state = state.copy(generatedCode = code, error = null, message = null)
    }

    /** Confirms the generated code (or a re-typed one) and derives + stores the master key. */
    fun confirmNewCode(words: List<String>) = storeCode(words, str(R.string.status_recovery_saved))

    /** Restores a master key from an existing 12-word code. */
    fun restoreWithCode(words: List<String>) = storeCode(words, str(R.string.status_recovery_accepted))

    private fun storeCode(words: List<String>, successMessage: String) {
        if (state.busy) return
        val cleaned = words.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
        if (!Bip39.isValid(cleaned)) {
            state = state.copy(error = str(R.string.error_recovery_invalid), message = null)
            return
        }
        state = state.copy(busy = true, error = null, message = null)
        viewModelScope.launch {
            val outcome = runCancellableIo {
                keyManager.storeSeed(Bip39.mnemonicToSeed(cleaned))
            }
            state = outcome.fold(
                onSuccess = {
                    savedStateHandle?.remove<ArrayList<String>>(KEY_GENERATED_CODE)
                    state.copy(
                        busy = false,
                        hasKey = true,
                        generatedCode = emptyList(),
                        error = null,
                        message = successMessage,
                    )
                },
                onFailure = {
                    state.copy(
                        busy = false,
                        error = it.message ?: str(R.string.error_recovery_save_failed),
                        message = null,
                    )
                },
            )
        }
    }

    // --- Backend selection ---

    fun setSafBackend(treeUri: String) {
        viewModelScope.launch {
            runIo {
                config.setSafBackend(treeUri)
                if (config.settings.first().fileBackupEnabled) {
                    FileBackupWorker.schedule(getApplication(), BackendType.SAF)
                }
            }.fold(
                onSuccess = { state = state.copy(message = str(R.string.status_folder_selected), error = null) },
                onFailure = { reportFailure(it) },
            )
        }
    }

    fun setWebDavBackend(url: String, user: String, password: String) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) {
            state = state.copy(error = str(R.string.error_webdav_url_empty), message = null)
            return
        }
        if (!isValidWebDavUrl(trimmedUrl)) {
            state = state.copy(error = str(R.string.error_webdav_url_invalid), message = null)
            return
        }
        viewModelScope.launch {
            runIo {
                config.setWebDavBackend(trimmedUrl, user.trim(), password)
                if (config.settings.first().fileBackupEnabled) {
                    FileBackupWorker.schedule(getApplication(), BackendType.WEBDAV)
                }
            }.fold(
                onSuccess = { state = state.copy(message = str(R.string.status_webdav_saved), error = null) },
                onFailure = { reportFailure(it) },
            )
        }
    }

    private fun isValidWebDavUrl(url: String): Boolean {
        val uri = url.toUri()
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }

    fun setAppBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            runIo { config.setAppBackupEnabled(enabled) }
                .onFailure { reportFailure(it) }
        }
    }

    fun setFileBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            runIo {
                config.setFileBackupEnabled(enabled)
                if (enabled) {
                    val backendType = config.settings.first().backendType
                    FileBackupWorker.schedule(getApplication(), backendType)
                } else {
                    FileBackupWorker.cancel(getApplication())
                }
            }.onFailure { reportFailure(it) }
        }
    }

    fun onFolderPicked(uri: Uri) {
        viewModelScope.launch {
            val granted = runIo {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            if (granted.isSuccess) {
                setSafBackend(uri.toString())
            } else {
                state = state.copy(
                    error = str(R.string.error_folder_permission),
                    message = null,
                )
            }
        }
    }

    fun onFolderPickerUnavailable() {
        state = state.copy(error = str(R.string.error_folder_picker_unavailable), message = null)
    }

    fun onMediaPermissionsUnavailable() {
        state = state.copy(error = str(R.string.error_permissions_unavailable), message = null)
    }

    fun onMediaPermissionsResult(grants: Map<String, Boolean>) {
        if (hasAnyMediaPermission(grants)) {
            backupFilesNow()
        } else {
            state = state.copy(
                error = str(R.string.error_media_permission),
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

    fun backupFilesNow() = withRepo(str(R.string.status_backing_up)) { repo ->
        val count = FileBackupManager(getApplication(), repo).backupAll()
        config.setLastRun(System.currentTimeMillis())
        quantityStr(R.plurals.status_backed_up_files, count)
    }

    fun restoreFilesNow() = withRepo(str(R.string.status_restoring)) { repo ->
        val count = FileBackupManager(getApplication(), repo).restoreAll()
        quantityStr(R.plurals.status_restored_files, count)
    }

    private fun withRepo(busyMessage: String, block: suspend (BackupRepository) -> String) {
        if (state.busy) return
        state = state.copy(busy = true, error = null, message = busyMessage)
        viewModelScope.launch {
            val outcome = runCancellableIo {
                val settings = config.settings.first()
                val backend = BackendFactory.create(getApplication(), settings)
                    ?: error(str(R.string.error_no_destination))
                if (!keyManager.hasMasterKey()) error(str(R.string.error_no_recovery_code))
                block(BackupRepository(backend, Crypto(keyManager.getMasterKey())))
            }
            state = outcome.fold(
                onSuccess = { state.copy(busy = false, message = it, error = null) },
                onFailure = {
                    state.copy(
                        busy = false,
                        message = null,
                        error = it.message ?: str(R.string.error_operation_failed),
                    )
                },
            )
        }
    }

    private fun reportFailure(err: Throwable) {
        state = state.copy(
            message = null,
            error = err.message ?: str(R.string.error_operation_failed),
        )
    }

    private fun str(@StringRes id: Int): String = getApplication<Application>().getString(id)

    private fun quantityStr(@PluralsRes id: Int, count: Int): String =
        getApplication<Application>().resources.getQuantityString(id, count, count)

    private suspend fun <T> runIo(block: suspend () -> T): Result<T> {
        val outcome = withContext(Dispatchers.IO) { runCatching { block() } }
        outcome.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        return outcome
    }

    private suspend fun <T> runCancellableIo(block: suspend () -> T): Result<T> =
        try {
            runIo(block)
        } catch (ce: CancellationException) {
            state = state.copy(busy = false)
            throw ce
        }

    fun dismissMessages() {
        state = state.copy(message = null, error = null)
    }

    /** SDK-scoped media permission sets and guarded launcher helpers for [BackupViewModel]. */
    companion object {
        private const val TAG = "BackupViewModel"
        private const val KEY_GENERATED_CODE = "generated_code"

        fun launchGuarded(onUnavailable: () -> Unit, launch: () -> Unit) {
            try {
                launch()
            } catch (_: ActivityNotFoundException) {
                onUnavailable()
            }
        }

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
