package com.vayunmathur.appstore.platform

import android.graphics.drawable.Drawable
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.InstalledInfo
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.installer.InstallStage
import com.vayunmathur.appstore.data.security.VerificationResult

/*
 * The UI contract between [AppStoreViewModel] and the screens.
 *
 * Screens take a state value plus an actions interface rather than the ViewModel itself,
 * so they can be rendered by a `@Preview` — see `src/screenshotTest`, which is where the
 * store listing images come from. It lives in `platform` rather than `ui` so the dependency
 * runs one way: `ui` depends on `platform`, and the ViewModel implements these interfaces.
 *
 * Section titles are plain strings rather than string resources because some of them come
 * from the server at runtime and the rest are resolved by the ViewModel, which holds a
 * Context. A preview supplies literals.
 */

/** How a row of apps is drawn. */
enum class SectionLayout {
    /** Horizontally scrolling tiles — a browsing row. */
    CAROUSEL,

    /** Vertical rows with summaries — a list you read. */
    LIST,
}

/** A titled group of apps on the home screen. */
data class AppSection(
    val id: String,
    val title: String,
    val apps: List<UnifiedApp>,
    val layout: SectionLayout = SectionLayout.CAROUSEL,
    /** Optional one-line explanation under the title. */
    val subtitle: String? = null,
)

/** Source filter, shared by search and the library. Ordering here implies no ranking. */
enum class SourceFilter(
    val source: AppSource?,
) {
    ALL(null),
    MODERN_APPS(AppSource.MODERN_APPS),
    PROPRIETARY(AppSource.PROPRIETARY),
    FDROID(AppSource.FDROID),
    IZZY(AppSource.IZZY),
    ACCRESCENT(AppSource.ACCRESCENT),
    WATCH_FACES(AppSource.WATCH_FACES),
}

/** Everything the home screen draws. */
data class HomeUiState(
    val sections: List<AppSection> = emptyList(),
    val categories: List<String> = emptyList(),
    val selectedCategory: String? = null,
    val updateCount: Int = 0,
    val installedPackages: Set<String> = emptySet(),
    val installedIcons: Map<String, Drawable> = emptyMap(),
    val stages: Map<String, InstallStage> = emptyMap(),
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
    /** Transient status line, e.g. what the sync is currently fetching. */
    val statusMessage: String = "",
)

/** Everything the browse screen draws: one home section's full catalogue. */
data class BrowseUiState(
    val sectionId: String = "",
    val title: String = "",
    val apps: List<UnifiedApp> = emptyList(),
    val isLoading: Boolean = false,
    val installedPackages: Set<String> = emptySet(),
    val installedIcons: Map<String, Drawable> = emptyMap(),
    val stages: Map<String, InstallStage> = emptyMap(),
)

/** Everything the search screen draws. */
data class SearchUiState(
    val query: String = "",
    val results: List<UnifiedApp> = emptyList(),
    val filter: SourceFilter = SourceFilter.ALL,
    val isSearching: Boolean = false,
    /** True once a search has run for [query], so "no results" can be told from "not yet". */
    val hasSearched: Boolean = false,
    /**
     * Play's half failed (e.g. rate-limited, issue #797) while the offline half answered.
     * Blank when Play answered or was never asked, so the list alone is the whole story.
     */
    val playError: String = "",
    val installedPackages: Set<String> = emptySet(),
    val installedIcons: Map<String, Drawable> = emptyMap(),
    val stages: Map<String, InstallStage> = emptyMap(),
    /** True while a watch is connected; gates the Watch Faces filter chip. */
    val watchConnected: Boolean = false,
)

/** Everything the app detail screen draws. [app] is null until one has been selected. */
data class AppDetailUiState(
    val app: UnifiedApp? = null,
    /** The installed copy of [app], or null when the package isn't installed. */
    val installedInfo: InstalledInfo? = null,
    /** Verdict of the last install attempt for this package. */
    val verification: VerificationResult? = null,
    val stage: InstallStage? = null,
    val installedIcon: Drawable? = null,
    /** True while richer details are being fetched over the network. */
    val isLoadingDetails: Boolean = false,
    /** True when a watch running the Wear OS App Store is connected. */
    val watchConnected: Boolean = false,
    /** True when [app] genuinely has a watch build and should show watch install controls. */
    val hasWatchVariant: Boolean = true,
    /** This app's sync state on the watch; NOT_DOWNLOADED when unknown/absent. */
    val wearState: com.vayunmathur.library.wearlink.appstore.PhoneWearState =
        com.vayunmathur.library.wearlink.appstore.PhoneWearState.NOT_DOWNLOADED,
    /** Why this app cannot be sent to the watch, or null when it can. */
    val wearIneligibleReason: String? = null,
    /** Plain-language detail for the last wear send/install result, where any. */
    val wearMessage: String? = null,
) {
    val isInstalled: Boolean get() = installedInfo != null

    /** Archived (API 35+): installed record kept, APK gone, data retained. */
    val isArchived: Boolean get() = installedInfo?.isArchived == true

    val hasUpdate: Boolean
        get() =
            installedInfo != null &&
                !isArchived &&
                (app?.versionCode ?: 0L) > installedInfo.versionCode
}

/**
 * Background update-check health, shown on the settings screen.
 *
 * The store's updates depend on periodic work the OS may stop running — battery
 * restriction, or GrapheneOS hibernation after long disuse — so the row reports
 * what is actually true rather than what was scheduled: when anything last
 * checked, whether the periodic work is still live, and whether the OS reports
 * background work restricted for this app (public ActivityManager API).
 */
data class UpdateCheckStatus(
    /** ms since epoch of the last completed check, foreground or background, 0 if never. */
    val lastCheckMs: Long = 0L,
    /** The unique periodic worker still has live (unfinished) work enqueued. */
    val scheduled: Boolean = false,
    /** WorkManager state name of that work (ENQUEUED, RUNNING, BLOCKED…), null when none. */
    val workerState: String? = null,
    /** The OS reports background work restricted for this app. */
    val backgroundRestricted: Boolean = false,
)

/** Everything the library screen draws: pending updates on top, up-to-date installed apps below. */
data class LibraryUiState(
    val updates: List<UnifiedApp> = emptyList(),
    /**
     * Newer versions of packages another store (or adb) installed. Listed under
     * their own header — each still updatable by an explicit tap — but never
     * part of an Update All run (#885).
     */
    val foreignUpdates: List<UnifiedApp> = emptyList(),
    /** Up-to-date installed apps matching [filter]. */
    val upToDateApps: List<UnifiedApp> = emptyList(),
    /** Active source filter applied to [upToDateApps] only (never to pending updates above). */
    val filter: SourceFilter = SourceFilter.ALL,
    /** Total installed app counts per source across both pending updates above and installed apps below. */
    val counts: Map<SourceFilter, Int> = emptyMap(),
    val watchConnected: Boolean = false,
    val installedIcons: Map<String, Drawable> = emptyMap(),
    /** Currently-installed info per package, so update rows can show old → new version names. */
    val installedInfos: Map<String, InstalledInfo> = emptyMap(),
    val stages: Map<String, InstallStage> = emptyMap(),
    val isChecking: Boolean = false,
    /** ms since epoch of the last completed check, 0 if never. */
    val lastCheckedAt: Long = 0L,
    val statusMessage: String = "",
    /** False until the first installed-apps sweep lands. */
    val hasLoaded: Boolean = true,
)

/**
 * Pure source-count and installed-list filtering for the Library screen:
 * counts span every attributed installed app (pending updates above plus
 * up-to-date apps below), while [filter] narrows only [upToDateApps].
 */
internal fun computeLibraryFilterState(
    updates: List<UnifiedApp>,
    foreignUpdates: List<UnifiedApp>,
    upToDateApps: List<UnifiedApp>,
    filter: SourceFilter,
): Pair<Map<SourceFilter, Int>, List<UnifiedApp>> {
    val allAttributed = updates + foreignUpdates + upToDateApps
    val counts =
        SourceFilter.entries.associateWith { sf ->
            if (sf.source == null) allAttributed.size else allAttributed.count { it.source == sf.source }
        }
    val filteredUpToDate =
        if (filter.source == null) upToDateApps else upToDateApps.filter { it.source == filter.source }
    return counts to filteredUpToDate
}

/**
 * Callbacks shared by every screen that can show an app.
 *
 * Every method has a no-op default so a preview can render a screen without supplying
 * behaviour — [Noop] is the whole implementation a preview needs.
 */
interface AppActions {
    fun install(app: UnifiedApp) {}

    fun openApp(packageName: String) {}

    /** Provides a no-op AppActions for previews and defaults. */
    companion object {
        val Noop: AppActions = object : AppActions {}
    }
}

/** Home-screen callbacks. */
interface HomeActions : AppActions {
    fun selectCategory(category: String?) {}

    fun refresh() {}

    /** Provides a no-op HomeActions for previews and defaults. */
    companion object {
        val Noop: HomeActions = object : HomeActions {}
    }
}

/** Search-screen callbacks. */
interface SearchActions : AppActions {
    fun setSearch(query: String) {}

    fun setSearchFilter(filter: SourceFilter) {}

    /** Provides a no-op SearchActions for previews and defaults. */
    companion object {
        val Noop: SearchActions = object : SearchActions {}
    }
}

/** Detail-screen callbacks. */
interface AppDetailActions : AppActions {
    fun uninstallApp(packageName: String) {}

    fun openInPlayStore(packageName: String) {}

    fun openInBrowser(url: String) {}

    fun shareApp(app: UnifiedApp) {}

    fun dismissInstallFailure(packageName: String) {}

    /** Stream this app's APK to the connected watch (user confirms install there). */
    fun sendToWatch(app: UnifiedApp) {}

    /** Ask the watch to surface its Install action; the tap still happens on the watch. */
    fun requestWatchInstall(packageName: String) {}

    /** Restore an archived app via the platform unarchive flow (API 35+). */
    fun restoreApp(packageName: String) {}

    /** Archive an installed app via the platform archive flow (API 35+). */
    fun archiveApp(packageName: String) {}

    /** Provides a no-op AppDetailActions for previews and defaults. */
    companion object {
        val Noop: AppDetailActions = object : AppDetailActions {}
    }
}

/** Library-screen callbacks. */
interface LibraryActions : AppActions {
    fun checkForUpdates() {}

    fun updateAll() {}

    fun setLibraryFilter(filter: SourceFilter) {}

    /** Provides a no-op LibraryActions for previews and defaults. */
    companion object {
        val Noop: LibraryActions = object : LibraryActions {}
    }
}
