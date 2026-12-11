package com.vayunmathur.uniflix.platform

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.data.AddonPrefs
import com.vayunmathur.uniflix.data.AddonStreamProvider
import com.vayunmathur.uniflix.data.JsStreamProvider
import com.vayunmathur.uniflix.data.NetworkClientBridge
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.ManifestError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant

/** One addon row in the manager: entity plus whether it is the default. */
data class AddonRow(
    val entity: AddonEntity,
    val isDefault: Boolean,
)

/**
 * A pending Arkose challenge for one addon. [username]/[password] are the
 * credentials just used for the failed sign-in, held in memory only so the
 * solved token can retry the same login automatically; they are never
 * persisted beyond the config the typed sign-in already stored, and the
 * whole request is cleared on success, retry failure, or dismiss.
 */
data class ArkoseChallengeRequest(
    val dbId: Long,
    val siteKey: String,
    val apiDomain: String,
    val username: String,
    val password: String,
    val blob: String = "", val language: String = "en-US",
)

private const val TAG = "AddonsViewModel"

/** Addon manager state: install by URL, enable/disable, default, priority, refresh. */
class AddonsViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = UniflixRepository.get(app)
    private val prefs = AddonPrefs(app)

    /** Resource string via the Application context (same plumbing as [friendlyError]). */
    private fun string(@StringRes resId: Int, vararg formatArgs: Any): String =
        getApplication<Application>().getString(resId, *formatArgs)

    var adding by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    /** dbId of the addon whose `login()` is currently running, or null. */
    var signingInDbId by mutableStateOf<Long?>(null)
        private set
    /** dbId of the addon whose health test is running, or null. */ var testingDbId by mutableStateOf<Long?>(null)
        private set
    /** Pending Arkose challenge awaiting a solved token, or null. In-memory only. */
    var arkoseChallenge by mutableStateOf<ArkoseChallengeRequest?>(null)
        private set

    /** Serializes installs so concurrent imports of one plugin never race. */
    private val importMutex = Mutex()

    /** Serializes refreshes per addon and owns the [refreshing] flag. */
    private val refreshGate = AddonRefreshGate { refreshing = it }

    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once the installed-addons DAO and default-addon pref emit at least once. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    val addons = combine(repository.addons, prefs.defaultAddonDbId) { entities, defaultId ->
        entities.map { AddonRow(it, it.dbId == defaultId) }
    }.onEach { _hasLoaded.value = true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Fetches the manifest at [url], validates it, and stores the addon. */
    fun addByUrl(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            importMutex.withLock {
                adding = true
                try {
                    val (base, manifest) = AddonStreamProvider.fetchManifest(url)
                    // Atomic install/update by plugin id in one DAO
                    // transaction; never a stale whole-entity upsert.
                    val result = repository.installAddon(
                        AddonEntity(
                            manifestUrl = "$base/manifest.json",
                            baseUrl = base,
                            addonId = manifest.id,
                            name = manifest.name,
                            version = manifest.version,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                    // Re-adding an installed URL replaces its identity in
                    // place (config/enabled/priority preserved), so report
                    // Updated, not Added.
                    AppMessages.show(
                        when {
                            !result.created && manifest.version.isNotBlank() ->
                                string(R.string.addon_updated_versioned, manifest.name, manifest.version)
                            !result.created -> string(R.string.addon_updated, manifest.name)
                            manifest.version.isNotBlank() ->
                                string(R.string.addon_added_versioned, manifest.name, manifest.version)
                            else -> string(R.string.addon_added, manifest.name)
                        },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (
                    @Suppress("TooGenericExceptionCaught")
                    e: Throwable,
                ) {
                    Log.error(TAG, "Add addon failed: ${e.message}", e)
                    AppMessages.show(getApplication<Application>().friendlyError(e))
                } finally {
                    adding = false
                }
            }
        }
    }

    /**
     * Reads a user-picked `.js` plugin file from [uri] on [Dispatchers.IO]
     * inside [viewModelScope] (surviving dialog dismissal without an unmanaged
     * scope), enforces the size cap, and installs it.
     */
    fun importJsFromUri(uri: Uri) {
        viewModelScope.launch {
            importMutex.withLock {
                adding = true
                try {
                    val source = withContext(Dispatchers.IO) {
                        readBoundedJsPluginText(getApplication(), uri)
                    }
                    installJsPluginLocked(source)
                } catch (e: CancellationException) {
                    throw e
                } catch (
                    @Suppress("TooGenericExceptionCaught")
                    e: Throwable,
                ) {
                    Log.error(TAG, "Import plugin failed: ${e.message}", e)
                    AppMessages.show(getApplication<Application>().friendlyError(e))
                } finally {
                    adding = false
                }
            }
        }
    }

    /** Validates [source] as a JS plugin and stores it. */
    fun addJsPlugin(source: String) {
        if (source.isBlank()) return
        viewModelScope.launch {
            importMutex.withLock {
                adding = true
                try {
                    installJsPluginLocked(source)
                } catch (e: CancellationException) {
                    throw e
                } catch (
                    @Suppress("TooGenericExceptionCaught")
                    e: Throwable,
                ) {
                    Log.error(TAG, "Add plugin failed: ${e.message}", e)
                    AppMessages.show(getApplication<Application>().friendlyError(e))
                } finally {
                    adding = false
                }
            }
        }
    }

    private suspend fun installJsPluginLocked(source: String) {
        val manifest = JsPluginManifest.parse(source)
        // Atomic install/update by plugin id: re-import replaces
        // source in place (config, enabled, priority, dbId kept).
        val result = repository.installAddon(
            AddonEntity(
                manifestUrl = "js:${manifest.id}",
                baseUrl = "",
                addonId = manifest.id,
                name = manifest.name,
                version = manifest.version,
                kind = AddonKind.JS,
                jsSource = source,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        AppMessages.show(
            when {
                !result.created && manifest.version.isNotBlank() ->
                    string(R.string.addon_updated_versioned, manifest.name, manifest.version)
                !result.created -> string(R.string.addon_updated, manifest.name)
                manifest.version.isNotBlank() ->
                    string(R.string.addon_added_versioned, manifest.name, manifest.version)
                else -> string(R.string.addon_added, manifest.name)
            },
        )
    }

    fun remove(row: AddonRow) {
        viewModelScope.launch {
            repository.deleteAddon(row.entity.dbId)
            if (row.isDefault) prefs.setDefaultAddonDbId(null)
        }
    }

    fun setEnabled(row: AddonRow, enabled: Boolean) {
        viewModelScope.launch {
            repository.setAddonEnabled(row.entity.dbId, enabled)
            // The star must not sit on a disabled addon (resolve skips it):
            // disabling the current default clears the stored default.
            if (!enabled && prefs.defaultAddonDbId.first() == row.entity.dbId) {
                prefs.setDefaultAddonDbId(null)
            }
        }
    }

    fun setDefault(row: AddonRow) {
        viewModelScope.launch {
            prefs.setDefaultAddonDbId(row.entity.dbId)
        }
    }

    fun clearDefault() {
        viewModelScope.launch { prefs.setDefaultAddonDbId(null) }
    }

    /** Swaps priorities with the neighbor above (lower number resolves first). */
    fun moveUp(rows: List<AddonRow>, row: AddonRow) {
        val index = rows.indexOfFirst { it.entity.dbId == row.entity.dbId }
        if (index <= 0) return
        val upper = rows[index - 1]
        viewModelScope.launch { repository.swapAddonPriorities(upper.entity.dbId, row.entity.dbId) }
    }

    /** Swaps priorities with the neighbor below. */
    fun moveDown(rows: List<AddonRow>, row: AddonRow) {
        val index = rows.indexOfFirst { it.entity.dbId == row.entity.dbId }
        if (index < 0 || index >= rows.lastIndex) return
        val lower = rows[index + 1]
        viewModelScope.launch { repository.swapAddonPriorities(row.entity.dbId, lower.entity.dbId) }
    }

    /** Re-fetches every installed manifest; per-addon failures land on that row's badge. */
    fun refreshAll() {
        viewModelScope.launch {
            refreshGate.all.withLock {
                refreshGate.begin()
                try {
                    val rows = addons.first()
                    var failures = 0
                    var refreshed = 0
                    var attempted = 0
                    for (row in rows) {
                        if (row.entity.kind == AddonKind.JS) continue
                        attempted++
                        refreshGate.mutexFor(row.entity.dbId).withLock {
                            runCatching {
                                val (base, manifest) =
                                    AddonStreamProvider.fetchManifest(row.entity.manifestUrl)
                                // Targeted identity update only: 0 rows means
                                // the addon was deleted mid-refresh — not
                                // refreshed, and it must stay deleted.
                                val updated = repository.updateAddonManifestIdentity(
                                    row.entity.dbId,
                                    row.entity.manifestUrl,
                                    base,
                                    manifest.id,
                                    manifest.name,
                                    manifest.version,
                                    System.currentTimeMillis(),
                                )
                                if (updated == 1) refreshed++
                            }.onFailure {
                                if (it is CancellationException) throw it
                                failures++
                                // A badge-write failure must not abort the
                                // loop or skip the remaining addons.
                                runCatching {
                                    repository.setAddonError(
                                        row.entity.dbId,
                                        getApplication<Application>().friendlyError(it),
                                    )
                                }
                            }
                        }
                    }
                    val message = if (failures == 0) {
                        string(R.string.addons_refreshed, refreshed)
                    } else {
                        string(R.string.addons_refresh_failed, failures, attempted)
                    }
                    AppMessages.show(message)
                } finally {
                    refreshGate.end()
                }
            }
        }
    }

    /** Re-fetches the manifest; updates identity, clears or sets [AddonEntity.lastError]. */
    fun refreshManifest(row: AddonRow) {
        if (row.entity.kind == AddonKind.JS) {
            AppMessages.show(string(R.string.addon_reimport_js, row.entity.name))
            return
        }
        viewModelScope.launch {
            refreshGate.mutexFor(row.entity.dbId).withLock {
                refreshGate.begin()
                try {
                    runCatching {
                        val (base, manifest) = AddonStreamProvider.fetchManifest(row.entity.manifestUrl)
                        val updated = repository.updateAddonManifestIdentity(
                            row.entity.dbId,
                            row.entity.manifestUrl,
                            base,
                            manifest.id,
                            manifest.name,
                            manifest.version,
                            System.currentTimeMillis(),
                        )
                        if (updated == 1) {
                            AppMessages.show(string(R.string.addon_refreshed, manifest.name))
                        } else {
                            // Deleted mid-refresh: not refreshed.
                            AppMessages.show(string(R.string.addon_no_longer_installed, manifest.name))
                        }
                    }.onFailure {
                        if (it is CancellationException) throw it
                        val message = getApplication<Application>().friendlyError(it)
                        runCatching { repository.setAddonError(row.entity.dbId, message) }
                        AppMessages.show(message)
                    }
                } finally {
                    refreshGate.end()
                }
            }
        }
    }

    /** Re-resolves identity without changing priority/enabled; reports reachability. */
    fun testAddon(row: AddonRow) {
        if (row.entity.kind == AddonKind.JS) {
            testJsPlugin(row)
            return
        }
        viewModelScope.launch {
            testingDbId = row.entity.dbId
            try {
                AddonStreamProvider.fetchManifest(row.entity.manifestUrl)
                repository.setAddonError(row.entity.dbId, null)
                AppMessages.show(string(R.string.addon_reachable, row.entity.name))
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                val message = getApplication<Application>().friendlyError(e)
                repository.setAddonError(row.entity.dbId, message)
                if (e !is ManifestError) Log.error(TAG, "Test addon failed: ${e.message}", e)
                AppMessages.show(message)
            } finally {
                testingDbId = null
            }
        }
    }

    /**
     * Runs the plugin health probe (`probe()` when defined, else the
     * login/servers fallback in [JsStreamProvider.probe]); failures land
     * persistently on the row badge (`lastError`, redacted like sign-in).
     */
    private fun testJsPlugin(row: AddonRow) {
        viewModelScope.launch {
            testingDbId = row.entity.dbId
            try {
                val manifest = JsPluginManifest.parse(row.entity.jsSource)
                val provider = JsStreamProvider(
                    manifest = manifest,
                    displayName = row.entity.name,
                    configJson = row.entity.configJson,
                    network = NetworkClientBridge,
                    onSaveConfig = addonConfigSaver(repository, row.entity.dbId)::save,
                )
                val result = provider.probe()
                if (!result.ok) {
                    throw IllegalStateException(result.detail.ifBlank { "health check failed at ${result.stage}" })
                }
                repository.setAddonError(row.entity.dbId, null)
                AppMessages.show(string(R.string.addon_works, row.entity.name, result.detail))
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                // An Arkose marker from a probe (no credentials context, no
                // dialog here) becomes the named guidance BEFORE any
                // persistence: the raw marker JSON must never reach lastError.
                val message = if (parseArkoseChallenge(e.message) != null) {
                    string(R.string.arkose_needs_security_check)
                } else {
                    pluginErrorText(
                        e,
                        *configSecretValues(row.entity.configJson).toTypedArray(),
                        fallback = string(R.string.addon_failed_no_message),
                    )
                }
                repository.setAddonError(row.entity.dbId, message)
                // Redacted text only, no throwable: the raw message/stack
                // can quote a server reply echoing a stored session secret.
                Log.error(TAG, "Test plugin failed: $message")
                AppMessages.show(message)
            } finally {
                testingDbId = null
            }
        }
    }

    /** Redacted diagnostics for [row] on this device, at this moment. */
    fun addonDiagnostics(row: AddonRow): String {
        val app = getApplication<Application>()
        val appVersion = runCatching {
            @Suppress("DEPRECATION")
            app.packageManager.getPackageInfo(app.packageName, 0).versionName
        }.getOrNull().orEmpty()
        return buildAddonDiagnostics(
            entity = row.entity,
            appVersion = appVersion,
            deviceModel = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            androidSdk = Build.VERSION.SDK_INT,
            timestampIso = Instant.now().toString(),
        )
    }

    /** Copies [addonDiagnostics] to the clipboard and confirms via the messenger. */
    fun copyAddonDiagnostics(row: AddonRow) {
        ExternalIntents.copyToClipboard(
            getApplication(), addonDiagnostics(row), "UniFlix diagnostics",
        )
        AppMessages.show(string(R.string.diagnostics_copied))
    }

    fun updateConfig(dbId: Long, config: String) {
        viewModelScope.launch {
            repository.setAddonConfig(dbId, config)
        }
    }

    /**
     * Signs a JS addon out locally via the saver (epoch bump + ordered
     * removal): clears the session keys (see [ADDON_SIGNOUT_KEYS]),
     * keeping the saved username / password and any user-set options
     * (e.g. Netflix `viewableId`) so the next Sign in or lazy resolve can
     * re-login without re-typing. Saves queued before the sign-out are
     * dropped by the epoch bump, so they cannot resurrect a session.
     * There is no server-side logout call in the plugin contract.
     */
    fun signOutAddon(dbId: Long) {
        viewModelScope.launch {
            val entity = repository.addonById(dbId) ?: return@launch
            addonConfigSaver(repository, dbId).signOutNow(ADDON_SIGNOUT_KEYS)
            repository.setAddonError(dbId, null)
            AppMessages.show(string(R.string.signed_out_of, entity.name))
        }
    }

    /**
     * Signs a JS addon in. When the plugin demands an Arkose challenge and
     * no token was supplied for this attempt, the raw marker never reaches
     * `lastError`: on a phone it is exposed as [arkoseChallenge] for the
     * WebView dialog; on TV ([isTv]) it becomes the phone sign-in guidance
     * message instead, since TV has no WebView challenge UI.
     */
    fun signInAddon(dbId: Long, username: String, password: String, isTv: Boolean = false) {
        launchSignIn(dbId, username, password, arkoseToken = null, arkoseSiteKey = null, isTv = isTv)
    }

    /** Retries sign-in with the solved [token]: token stays transient, site key persists. */
    fun signInWithArkoseToken(token: String) {
        val request = arkoseChallenge ?: return
        // Capture first, then clear: the retry must not re-open the dialog,
        // and a rejected/expired token surfaces the plugin's own text below.
        arkoseChallenge = null
        if (token.isBlank()) {
            val message = string(R.string.arkose_security_check_no_token)
            viewModelScope.launch { repository.setAddonError(request.dbId, message) }
            AppMessages.show(message)
            return
        }
        launchSignIn(request.dbId, request.username, request.password, token, request.siteKey, isTv = false)
    }

    /** Drops the pending challenge without retrying (user cancelled). */
    fun dismissArkoseChallenge() { arkoseChallenge = null }

    private fun launchSignIn(
        dbId: Long,
        username: String,
        password: String,
        arkoseToken: String?,
        arkoseSiteKey: String?,
        isTv: Boolean,
    ) {
        viewModelScope.launch {
            signingInDbId = dbId
            var storedConfigJson = "{}"
            try {
                val entity = repository.addonById(dbId) ?: error("Addon not found")
                storedConfigJson = entity.configJson
                performPluginSignIn(entity, username, password, arkoseToken, arkoseSiteKey)
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                handleSignInFailure(
                    dbId = dbId,
                    username = username,
                    password = password,
                    arkoseToken = arkoseToken,
                    storedConfigJson = storedConfigJson,
                    isTv = isTv,
                    error = e,
                )
            } finally {
                signingInDbId = null
            }
        }
    }

    private suspend fun performPluginSignIn(
        entity: AddonEntity,
        username: String,
        password: String,
        arkoseToken: String?,
        arkoseSiteKey: String?,
    ) {
        var providerConfig =
            mergeConfigJson(entity.configJson, mapOf("username" to username, "password" to password))
        if (arkoseToken != null && arkoseSiteKey != null) {
            // Transient only: handed to this login() call, never persisted below.
            providerConfig = mergeConfigJson(
                providerConfig,
                mapOf("arkoseToken" to arkoseToken, "arkoseSiteKey" to arkoseSiteKey),
            )
        }
        val manifest = JsPluginManifest.parse(entity.jsSource)
        val saver = addonConfigSaver(repository, entity.dbId)
        val provider = JsStreamProvider(
            manifest = manifest,
            displayName = entity.name,
            configJson = providerConfig,
            network = NetworkClientBridge,
            // Mid-call saves persist like resolve; the Arkose token is stripped, the site key may persist.
            onSaveConfig = { updates -> saver.save(withoutArkoseKeys(updates)) },
        )
        val session = provider.login()
        // Merge (never overwrite the stale snapshot); strip the token, keep credentials + session.
        saver.mergeNow(
            mapOf("username" to username, "password" to password) + withoutArkoseKeys(session),
        )
        if (arkoseChallenge?.dbId == entity.dbId) arkoseChallenge = null
        repository.setAddonError(entity.dbId, null)
        AppMessages.show(string(R.string.signed_in_to, entity.name))
    }

    private suspend fun handleSignInFailure(
        dbId: Long,
        username: String,
        password: String,
        arkoseToken: String?,
        storedConfigJson: String,
        isTv: Boolean,
        error: Throwable,
    ) {
        // Intercept the challenge marker only when no token was supplied this
        // attempt. A retried login that fails — even if it somehow re-throws
        // the marker — falls through to the plugin's named rejected/expired
        // text shown verbatim below.
        val challenge = if (arkoseToken == null) parseArkoseChallenge(error.message) else null
        if (challenge != null) {
            if (isTv) {
                val message = string(R.string.arkose_tv_phone_sign_in)
                repository.setAddonError(dbId, message)
                AppMessages.show(message)
            } else {
                arkoseChallenge = ArkoseChallengeRequest(
                    dbId = dbId,
                    siteKey = challenge.siteKey,
                    apiDomain = challenge.apiDomain,
                    username = username,
                    password = password,
                    blob = challenge.blob,
                    language = challenge.language,
                )
                repository.setAddonError(dbId, null)
            }
            return
        }
        // Verbatim plugin/server text, persisted on the row badge (lastError)
        // as well as shown, so it survives the message. Redact typed
        // credentials, the one-shot Arkose token, AND every session secret
        // already stored in the config.
        val secrets = listOf(username, password) +
            listOfNotNull(arkoseToken) + configSecretValues(storedConfigJson)
        val message = pluginErrorText(
            error,
            *secrets.toTypedArray(),
            fallback = string(R.string.addon_failed_no_message),
        )
        repository.setAddonError(dbId, message)
        Log.error(TAG, "Addon sign-in failed: $message")
        AppMessages.show(message)
    }
}
