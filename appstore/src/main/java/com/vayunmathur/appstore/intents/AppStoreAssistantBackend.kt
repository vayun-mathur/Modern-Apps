package com.vayunmathur.appstore.intents

import android.content.Context
import com.vayunmathur.appstore.data.AppStoreDatabaseRepository
import com.vayunmathur.appstore.data.CatalogRepository
import com.vayunmathur.appstore.data.InstalledAppsRepository
import com.vayunmathur.appstore.data.SettingsRepository
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.library.intents.appstore.AppHitData
import com.vayunmathur.library.intents.appstore.AppStoreSearchQuery
import com.vayunmathur.library.intents.appstore.AppUpdatesData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Default catalogue hits returned when the caller names no limit. */
internal const val DEFAULT_SEARCH_LIMIT = 5

/** Hard provider-side cap on catalogue hits; a larger request is clamped. */
internal const val MAX_SEARCH_LIMIT = 10

/** Hard provider-side cap on one hit's summary length. */
internal const val MAX_SUMMARY_CHARS = 120

/** Hard provider-side cap on app names in the available-updates summary. */
internal const val MAX_UPDATE_NAMES = 10

/**
 * Seam behind the appstore assistant intents. Production delegates to the
 * local catalogue (`CatalogRepository.searchLocal`) and the installed-app
 * update check (`CatalogRepository.updatesFor`); tests install a fake so
 * provider logic (limit clamp, summary truncation, update summary) is
 * asserted without a database or PackageManager.
 *
 * Read-only: this seam deliberately exposes no install, update, uninstall
 * or download call.
 */
internal interface AppStoreAssistantBackend {
    suspend fun search(query: String, limit: Int): List<UnifiedApp>
    suspend fun updates(): List<UnifiedApp>
}

internal class RealAppStoreAssistantBackend(context: Context) : AppStoreAssistantBackend {
    private val appContext = context.applicationContext

    override suspend fun search(query: String, limit: Int): List<UnifiedApp> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val enabled = SettingsRepository(appContext, scope).readEnabledSources()
            val catalog = CatalogRepository(
                appContext,
                AppStoreDatabaseRepository.get(appContext).database,
                scope,
            )
            return catalog.searchLocal(query, limit).filter { it.source in enabled }
        } finally {
            scope.cancel()
        }
    }

    override suspend fun updates(): List<UnifiedApp> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val enabled = SettingsRepository(appContext, scope).readEnabledSources()
            val catalog = CatalogRepository(
                appContext,
                AppStoreDatabaseRepository.get(appContext).database,
                scope,
            )
            val installed = InstalledAppsRepository(appContext)
            installed.refresh(loadIcons = false)
            return catalog.updatesFor(installed.updatable.value).filter { it.source in enabled }
        } finally {
            scope.cancel()
        }
    }
}

/** Test seam, mirroring the `overrideForTest` singletons elsewhere. */
internal var appStoreAssistantBackendForTest: AppStoreAssistantBackend? = null

internal fun appStoreAssistantBackend(context: Context): AppStoreAssistantBackend =
    appStoreAssistantBackendForTest ?: RealAppStoreAssistantBackend(context)

/** Clamps a requested limit into 1..[MAX_SEARCH_LIMIT]; non-positive means default. */
internal fun clampSearchLimit(limit: Int): Int =
    if (limit <= 0) DEFAULT_SEARCH_LIMIT else limit.coerceAtMost(MAX_SEARCH_LIMIT)

/** Maps one catalogue row to its wire hit, truncating the summary provider-side. */
internal fun UnifiedApp.toAppHit(): AppHitData = AppHitData(
    packageName = packageName,
    name = name,
    summary = summary.take(MAX_SUMMARY_CHARS),
)

/**
 * Validates and answers a catalogue search: a blank query returns nothing,
 * the limit is clamped to [MAX_SEARCH_LIMIT], and every summary is capped.
 * Reads the local catalogue only; never triggers a sync or a download.
 */
internal suspend fun searchApps(
    input: AppStoreSearchQuery,
    backend: AppStoreAssistantBackend,
): List<AppHitData> {
    val query = input.query.trim()
    if (query.isEmpty()) return emptyList()
    val limit = clampSearchLimit(input.limit)
    return backend.search(query, limit).take(limit).map { it.toAppHit() }
}

/**
 * Validates and answers the available-updates summary: [AppUpdatesData.count]
 * is the full number of apps with updates, while at most [MAX_UPDATE_NAMES]
 * names cross the wire. Read-only; applies no update.
 */
internal suspend fun getAppUpdates(
    backend: AppStoreAssistantBackend,
): AppUpdatesData {
    val updates = backend.updates()
    return AppUpdatesData(
        count = updates.size,
        names = updates.take(MAX_UPDATE_NAMES).map { it.name },
    )
}
