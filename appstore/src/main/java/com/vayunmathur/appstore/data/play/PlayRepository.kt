package com.vayunmathur.appstore.data.play

import android.content.Context
import com.vayunmathur.appstore.data.AppProvider
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.FormFactor
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException

/**
 * First-party repository for curated Play charts (`https://static.maproj.org/play/v1/charts.json`)
 * and on-demand proprietary app search, details, update checks, and downloads via
 * `https://api.maproj.org/api/play/`.
 *
 * Requires no on-device login, account dispensing, or device check-in.
 */
open class PlayRepository(
    private val context: Context,
    private val client: ServerPlayClient = ServerPlayClient(context),
    private val isEnabledProvider: () -> Boolean = { true },
) {
    private val isTv: Boolean by lazy { FormFactor.isTv(context) }

    private val _lastError = MutableStateFlow<String?>(null)

    /** Most recent user-facing error from Play charts or `api.maproj.org/api/play/`, or null when healthy. */
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** Whether the unified Proprietary source is currently enabled. */
    open val isEnabled: Boolean get() = isEnabledProvider()

    private fun List<UnifiedApp>.filterTv(): List<UnifiedApp> = AppProvider.filterTvCompatible(isTv, this)

    private fun UnifiedApp.filterTv(): UnifiedApp? = AppProvider.filterTvCompatible(isTv, listOf(this)).firstOrNull()

    /** Fetches curated top chart clusters from `GET https://static.maproj.org/play/v1/charts.json`. */
    open suspend fun topCharts(): List<PlayCluster> =
        try {
            val response = client.charts()
            _lastError.value = null
            response.clusters.mapNotNull { cluster ->
                val apps =
                    AppProvider
                        .filterTargetSdk(cluster.apps.map { it.toUnifiedApp() })
                        .distinctBy { it.packageName }
                        .filterTv()
                if (apps.isEmpty()) {
                    null
                } else {
                    PlayCluster(
                        id = cluster.id.ifBlank { cluster.title },
                        title = cluster.title,
                        apps = apps,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (expected: ServerPlayException) {
            Log.status(TAG, "topCharts failed: ${expected.message}")
            _lastError.value = expected.message
            emptyList()
        } catch (expected: IOException) {
            Log.status(TAG, "topCharts failed", expected)
            _lastError.value = expected.message ?: "request failed"
            emptyList()
        }

    /** Searches proprietary listings via `GET /api/play/search`. */
    open suspend fun search(query: String): List<UnifiedApp> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return emptyList()
        return try {
            val response = client.search(trimmed)
            _lastError.value = null
            response.apps
                .map { it.toUnifiedApp() }
                .distinctBy { it.packageName }
                .filterTv()
        } catch (e: CancellationException) {
            throw e
        } catch (expected: ServerPlayException) {
            Log.status(TAG, "search failed: ${expected.message}")
            _lastError.value = expected.message
            emptyList()
        } catch (expected: IOException) {
            Log.status(TAG, "search failed", expected)
            _lastError.value = expected.message ?: "request failed"
            emptyList()
        }
    }

    /** Fetches full listing details via `GET /api/play/details/<pkg>`. */
    open suspend fun details(packageName: String): UnifiedApp? =
        try {
            val response = client.details(packageName)
            _lastError.value = null
            response?.toUnifiedApp()?.filterTv()
        } catch (e: CancellationException) {
            throw e
        } catch (expected: ServerPlayException) {
            Log.status(TAG, "details failed for $packageName: ${expected.message}")
            _lastError.value = expected.message
            null
        } catch (expected: IOException) {
            Log.status(TAG, "details failed for $packageName", expected)
            _lastError.value = expected.message ?: "request failed"
            null
        }

    /**
     * Checks latest versions for [packages] via `POST /api/play/updates`.
     *
     * Returns `null` when the server request fails so callers can keep prior results
     * rather than mistaking a transient error for "no updates available".
     */
    open suspend fun checkUpdates(packages: List<String>): List<UnifiedApp>? {
        if (packages.isEmpty()) return emptyList()
        return try {
            val out = mutableListOf<UnifiedApp>()
            for (chunk in packages.chunked(UPDATES_BATCH_SIZE)) {
                val response = client.updates(chunk)
                out += response.updates.map { it.toUnifiedApp() }
            }
            _lastError.value = null
            out.distinctBy { it.packageName }.filterTv()
        } catch (e: CancellationException) {
            throw e
        } catch (expected: ServerPlayException) {
            Log.status(TAG, "checkUpdates failed: ${expected.message}")
            _lastError.value = expected.message
            null
        } catch (expected: IOException) {
            Log.status(TAG, "checkUpdates failed", expected)
            _lastError.value = expected.message ?: "request failed"
            null
        }
    }

    /**
     * Requests on-demand APK/split download URLs and SHA-256 hashes from
     * `POST /api/play/download/<pkg>`. Propagates errors to [com.vayunmathur.appstore.data.installer.InstallCoordinator].
     */
    open suspend fun resolveDownloadFiles(packageName: String): PlayDownloadResponse =
        try {
            client.requestDownload(packageName).also { _lastError.value = null }
        } catch (expected: ServerPlayException) {
            _lastError.value = expected.message
            throw expected
        } catch (expected: IOException) {
            _lastError.value = expected.message ?: "download failed"
            throw expected
        }

    /** Clears any displayed error banner (e.g., when the user disables Proprietary). */
    fun clearError() {
        _lastError.value = null
    }

    private companion object {
        const val TAG = "PlayRepository"
        const val UPDATES_BATCH_SIZE = 100
    }
}
