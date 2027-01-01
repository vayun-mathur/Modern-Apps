package com.vayunmathur.appstore.ui

import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.AppTracker
import com.vayunmathur.appstore.data.InstalledInfo
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.installer.InstallStage
import com.vayunmathur.appstore.data.security.VerificationResult
import com.vayunmathur.appstore.platform.AppDetailActions
import com.vayunmathur.appstore.platform.AppDetailUiState
import com.vayunmathur.appstore.platform.AppSection
import com.vayunmathur.appstore.platform.BrowseUiState
import com.vayunmathur.appstore.platform.HomeActions
import com.vayunmathur.appstore.platform.HomeUiState
import com.vayunmathur.appstore.platform.LibraryActions
import com.vayunmathur.appstore.platform.LibraryUiState
import com.vayunmathur.appstore.platform.SearchActions
import com.vayunmathur.appstore.platform.SearchUiState
import com.vayunmathur.appstore.platform.SectionLayout
import com.vayunmathur.appstore.platform.SourceFilter
import com.vayunmathur.appstore.platform.TvDetailUiState
import com.vayunmathur.appstore.platform.TvLibraryUiState
import com.vayunmathur.appstore.platform.TvSearchUiState
import com.vayunmathur.appstore.platform.TvUpdatesUiState
import com.vayunmathur.appstore.platform.UpdateCheckStatus
import com.vayunmathur.appstore.platform.computeLibraryFilterState
import com.vayunmathur.appstore.ui.tv.TvStoreDetailScreen
import com.vayunmathur.appstore.ui.tv.TvStoreLibraryScreen
import com.vayunmathur.appstore.ui.tv.TvStoreSearchScreen
import com.vayunmathur.appstore.ui.tv.TvStoreUpdatesScreen
import com.vayunmathur.library.tv.MaTvTheme
import com.vayunmathur.library.tv.TvAccent
import com.vayunmathur.library.tv.TvAppFrame
import com.vayunmathur.library.tv.TvDestination
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconPackage
import com.vayunmathur.library.ui.IconProvider
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.wearlink.appstore.PhoneWearState
import androidx.tv.material3.MaterialTheme as TvMaterialTheme

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val TV = "spec:width=960dp,height=540dp,dpi=320"
private const val FIXED_CHECK_MS = 1_785_566_534_600L

private fun swatch(
    top: Long,
    bottom: Long,
): Drawable =
    GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(top.toInt(), bottom.toInt()),
    )

private fun activeUpdateCheckStatus(): UpdateCheckStatus =
    UpdateCheckStatus(
        lastCheckMs = FIXED_CHECK_MS,
        scheduled = true,
        workerState = "ENQUEUED",
    )

/**
 * Non-store screenshot previews (`group = "translate"`) covering empty, error,
 * detail, source, update, TV, wear-sync and snackbar states so every translatable
 * string in `res/values/strings.xml` carries an exact red-box entry in
 * `metadata_data/photos/appstore/strings.json`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-home-sections-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90HomeSectionsA() {
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                state =
                    HomeUiState(
                        isSyncing = true,
                        statusMessage = "",
                        sections =
                            listOf(
                                AppSection(
                                    id = "modern",
                                    title = stringResource(R.string.section_modern_apps),
                                    subtitle = stringResource(R.string.section_modern_apps_subtitle),
                                    apps = listOf(SAMPLE_CALC),
                                    layout = SectionLayout.LIST,
                                ),
                                AppSection(
                                    id = "play-top",
                                    title = stringResource(R.string.section_play_top_charts),
                                    apps = listOf(SAMPLE_PLAY),
                                    layout = SectionLayout.LIST,
                                ),
                                AppSection(
                                    id = "modern-recent",
                                    title = stringResource(R.string.section_modern_apps_recent),
                                    subtitle = stringResource(R.string.section_modern_apps_recent_subtitle),
                                    apps = listOf(SAMPLE_MAPS),
                                    layout = SectionLayout.LIST,
                                ),
                                AppSection(
                                    id = "proprietary-recent",
                                    title = stringResource(R.string.section_proprietary_recent),
                                    subtitle = stringResource(R.string.section_proprietary_recent_subtitle),
                                    apps = listOf(SAMPLE_PROP),
                                    layout = SectionLayout.LIST,
                                ),
                            ),
                        installedIcons = SAMPLE_ICONS,
                    ),
                actions = HomeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-home-sections-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91HomeSectionsB() {
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                state =
                    HomeUiState(
                        statusMessage = "",
                        sections =
                            listOf(
                                AppSection(
                                    id = "fdroid-recent",
                                    title = stringResource(R.string.section_fdroid_recent),
                                    subtitle = stringResource(R.string.section_fdroid_recent_subtitle),
                                    apps = listOf(SAMPLE_AEGIS),
                                    layout = SectionLayout.LIST,
                                ),
                                AppSection(
                                    id = "izzy-recent",
                                    title = stringResource(R.string.section_izzy_recent),
                                    subtitle = stringResource(R.string.section_izzy_recent_subtitle),
                                    apps = listOf(SAMPLE_IZZY),
                                    layout = SectionLayout.LIST,
                                ),
                                AppSection(
                                    id = "accrescent",
                                    title = stringResource(R.string.section_accrescent),
                                    subtitle = stringResource(R.string.section_accrescent_subtitle),
                                    apps = listOf(SAMPLE_ACCRESCENT),
                                    layout = SectionLayout.LIST,
                                ),
                                AppSection(
                                    id = "watch-faces",
                                    title = stringResource(R.string.section_watch_faces),
                                    subtitle = stringResource(R.string.section_watch_faces_subtitle),
                                    apps = listOf(SAMPLE_FACE),
                                    layout = SectionLayout.LIST,
                                ),
                            ),
                        installedIcons = SAMPLE_ICONS,
                    ),
                actions = HomeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-home-category", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92HomeCategory() {
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                state =
                    HomeUiState(
                        categories = listOf("Security", "Internet"),
                        selectedCategory = "Security",
                        sections =
                            listOf(
                                AppSection(
                                    id = "cat-Security",
                                    title = "Security",
                                    subtitle = stringResource(R.string.section_category_subtitle),
                                    apps = listOf(SAMPLE_AEGIS),
                                    layout = SectionLayout.LIST,
                                ),
                            ),
                        installedIcons = SAMPLE_ICONS,
                    ),
                actions = HomeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-home-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93HomeEmpty() {
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                state =
                    HomeUiState(
                        sections = emptyList(),
                        statusMessage = stringResource(R.string.sync_all_sources_off),
                    ),
                actions = HomeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-browse-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94BrowseEmpty() {
        DynamicTheme(darkTheme = true) {
            BrowseScreen(
                state =
                    BrowseUiState(
                        sectionId = "modern",
                        title = stringResource(R.string.section_modern_apps),
                        apps = emptyList(),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-browse-stages", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95BrowseStages() {
        DynamicTheme(darkTheme = true) {
            BrowseScreen(
                state =
                    BrowseUiState(
                        sectionId = "modern",
                        title = stringResource(R.string.section_modern_apps),
                        apps = listOf(SAMPLE_CALC, SAMPLE_MAPS, SAMPLE_AEGIS, SAMPLE_IZZY, SAMPLE_ACCRESCENT),
                        installedIcons = SAMPLE_ICONS,
                        stages =
                            mapOf(
                                SAMPLE_CALC.packageName to InstallStage.Preparing,
                                SAMPLE_MAPS.packageName to InstallStage.Downloading(0.45f),
                                SAMPLE_AEGIS.packageName to InstallStage.Verifying,
                                SAMPLE_IZZY.packageName to InstallStage.Installing,
                                SAMPLE_ACCRESCENT.packageName to InstallStage.Failed("Signature mismatch"),
                            ),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-search-prompt", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SearchPrompt() {
        DynamicTheme(darkTheme = true) {
            SearchScreen(
                state = SearchUiState(query = "", watchConnected = true),
                actions = SearchActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97SearchEmpty() {
        DynamicTheme(darkTheme = true) {
            SearchScreen(
                state =
                    SearchUiState(
                        query = "nonexistent",
                        results = emptyList(),
                        hasSearched = true,
                    ),
                actions = SearchActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-search-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98SearchError() {
        DynamicTheme(darkTheme = true) {
            SearchScreen(
                state =
                    SearchUiState(
                        query = "maps",
                        results = emptyList(),
                        hasSearched = true,
                        playError = stringResource(R.string.play_unavailable, "Rate limited"),
                    ),
                actions = SearchActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-library-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99LibraryEmpty() {
        DynamicTheme(darkTheme = true) {
            LibraryScreen(
                state =
                    LibraryUiState(
                        updates = emptyList(),
                        foreignUpdates = emptyList(),
                        upToDateApps = emptyList(),
                        isChecking = false,
                        hasLoaded = true,
                    ),
                actions = LibraryActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-updates-checking", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101UpdatesChecking() {
        DynamicTheme(darkTheme = true) {
            LibraryScreen(
                state =
                    LibraryUiState(
                        isChecking = true,
                        statusMessage = "",
                    ),
                actions = LibraryActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-updates-foreign", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102UpdatesForeign() {
        DynamicTheme(darkTheme = true) {
            val noNameApp = SAMPLE_CALC.copy(versionName = null, versionCode = 181)
            val updates = listOf(noNameApp)
            val foreignUpdates = listOf(SAMPLE_AEGIS.copy(versionName = "3.4.1", versionCode = 341))
            val (counts, filteredUpToDate) =
                computeLibraryFilterState(
                    updates = updates,
                    foreignUpdates = foreignUpdates,
                    upToDateApps = emptyList(),
                    filter = SourceFilter.ALL,
                )
            LibraryScreen(
                state =
                    LibraryUiState(
                        statusMessage = stringResource(R.string.updates_progress, "Calculator", 1, 3),
                        updates = updates,
                        foreignUpdates = foreignUpdates,
                        upToDateApps = filteredUpToDate,
                        counts = counts,
                        installedIcons = SAMPLE_ICONS,
                        installedInfos =
                            mapOf(
                                noNameApp.packageName to
                                    InstalledInfo(
                                        packageName = noNameApp.packageName,
                                        name = noNameApp.name,
                                        versionName = null,
                                        versionCode = 180,
                                    ),
                                SAMPLE_AEGIS.packageName to
                                    InstalledInfo(
                                        packageName = SAMPLE_AEGIS.packageName,
                                        name = SAMPLE_AEGIS.name,
                                        versionName = "3.4.0",
                                        versionCode = 340,
                                    ),
                            ),
                    ),
                actions = LibraryActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "103-sources-disabled", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103SourcesDisabled() {
        DynamicTheme(darkTheme = true) {
            SourcesScreen(
                autoInstallUpdates = false,
                enabledSources = emptySet(),
                watchConnected = true,
                updateCheckStatus =
                    UpdateCheckStatus(
                        lastCheckMs = 0L,
                        scheduled = false,
                        backgroundRestricted = true,
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "104-update-check-active", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104UpdateCheckActive() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                    UpdateCheckStatusCard(status = activeUpdateCheckStatus())
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "105-detail-play-facts", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105DetailPlayFacts() {
        DynamicTheme(darkTheme = true) {
            AppDetailScreen(
                state =
                    AppDetailUiState(
                        app =
                            SAMPLE_PLAY.copy(
                                summary = "",
                                description = "",
                                versionName = "2.1.0",
                                versionCode = 210,
                                sizeBytes = 12_400_000,
                                rating = 4.6f,
                                ratingCount = 42_000,
                                installs = 5_000_000,
                                license = "Apache-2.0",
                                targetSdk = 35,
                                permissions = listOf("android.permission.INTERNET"),
                                reproducible = true,
                                containsAds = true,
                                privacyPolicyUrl = "https://example.com/privacy",
                            ),
                        verification = VerificationResult.Rejected("Signing key mismatch"),
                        installedIcon = SAMPLE_ICONS[SAMPLE_PLAY.packageName],
                    ),
                actions = AppDetailActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "106-detail-installed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106DetailInstalled() {
        DynamicTheme(darkTheme = true) {
            AppDetailScreen(
                state =
                    AppDetailUiState(
                        app =
                            SAMPLE_AEGIS.copy(
                                versionName = "3.4.1",
                                versionCode = 341,
                                description =
                                    "Aegis is a free, secure and open source app for Android to manage your " +
                                        "two-factor authentication tokens.\n\n" +
                                        "Vaults are encrypted with AES-256 and can be unlocked with a password " +
                                        "or your fingerprint. Backups are written to a location you choose and " +
                                        "nothing leaves the device.",
                            ),
                        installedInfo =
                            InstalledInfo(
                                packageName = SAMPLE_AEGIS.packageName,
                                name = SAMPLE_AEGIS.name,
                                versionName = "3.4.1",
                                versionCode = 341,
                            ),
                        stage = InstallStage.Failed("Hash mismatch"),
                        verification = VerificationResult.Unverified("No checksum published"),
                        installedIcon = SAMPLE_ICONS[SAMPLE_AEGIS.packageName],
                    ),
                actions = AppDetailActions.Noop,
                initialDescriptionExpanded = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "107-detail-archived-wear", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107DetailArchivedWear() {
        DynamicTheme(darkTheme = true) {
            AppDetailScreen(
                state =
                    AppDetailUiState(
                        app = SAMPLE_CALC,
                        installedInfo =
                            InstalledInfo(
                                packageName = SAMPLE_CALC.packageName,
                                name = SAMPLE_CALC.name,
                                versionName = "1.8.0",
                                versionCode = 180,
                                isArchived = true,
                            ),
                        watchConnected = true,
                        wearState = PhoneWearState.NOT_DOWNLOADED,
                        installedIcon = SAMPLE_ICONS[SAMPLE_CALC.packageName],
                    ),
                actions = AppDetailActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "108-wear-states-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108WearStatesA() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppWearSection(
                        state =
                            AppDetailUiState(
                                app = SAMPLE_CALC,
                                watchConnected = true,
                                wearState = PhoneWearState.SENDING,
                            ),
                        actions = AppDetailActions.Noop,
                    )
                    AppWearSection(
                        state =
                            AppDetailUiState(
                                app = SAMPLE_CALC,
                                watchConnected = true,
                                wearState = PhoneWearState.ON_WATCH,
                            ),
                        actions = AppDetailActions.Noop,
                    )
                    AppWearSection(
                        state =
                            AppDetailUiState(
                                app = SAMPLE_CALC,
                                watchConnected = true,
                                wearState = PhoneWearState.INSTALL_REQUESTED,
                            ),
                        actions = AppDetailActions.Noop,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "109-wear-states-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109WearStatesB() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppWearSection(
                        state =
                            AppDetailUiState(
                                app = SAMPLE_CALC,
                                watchConnected = true,
                                wearState = PhoneWearState.INSTALLED,
                            ),
                        actions = AppDetailActions.Noop,
                    )
                    AppWearSection(
                        state =
                            AppDetailUiState(
                                app = SAMPLE_CALC,
                                watchConnected = true,
                                wearState = PhoneWearState.FAILED,
                                wearMessage = "Watch disconnected",
                            ),
                        actions = AppDetailActions.Noop,
                    )
                    AppWearSection(
                        state =
                            AppDetailUiState(
                                app = SAMPLE_CALC,
                                watchConnected = true,
                                wearState = PhoneWearState.FAILED,
                                wearMessage = null,
                            ),
                        actions = AppDetailActions.Noop,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "110-screenshot-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110ScreenshotFailed() {
        DynamicTheme(darkTheme = true) {
            ScreenshotViewerScreen(
                appName = SAMPLE_AEGIS.name,
                urls = listOf("https://example.com/1.png"),
                initialIndex = 0,
                onClose = {},
                initialLoadFailed = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "111-sync-statuses", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111SyncStatuses() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StatusLine(stringResource(R.string.sync_step_fdroid))
                    StatusLine(stringResource(R.string.sync_step_izzy))
                    StatusLine(stringResource(R.string.sync_step_modern_apps))
                    StatusLine(stringResource(R.string.sync_step_proprietary))
                    StatusLine(stringResource(R.string.sync_step_watch_faces))
                    StatusLine(pluralStringResource(R.plurals.sync_done, 42, 42))
                    StatusLine(stringResource(R.string.sync_failed_all))
                    StatusLine(stringResource(R.string.sync_failed_fdroid))
                    StatusLine(stringResource(R.string.sync_failed_izzy))
                    StatusLine(stringResource(R.string.sync_failed_modern_apps))
                    StatusLine(stringResource(R.string.sync_failed_proprietary))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "112-install-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112InstallSnackbars() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Snackbar { Text(stringResource(R.string.install_started, "Calculator")) }
                    Snackbar { Text(stringResource(R.string.install_started_unverified, "Calculator")) }
                    Snackbar { Text(stringResource(R.string.install_blocked, "Calculator", "Signing key mismatch")) }
                    Snackbar { Text(stringResource(R.string.install_failed, "Calculator")) }
                    Snackbar {
                        Text(
                            stringResource(
                                R.string.install_failed_reason,
                                "com.example.app",
                                "not enough storage",
                            ),
                        )
                    }
                    Snackbar { Text(pluralStringResource(R.plurals.updates_batch_installed, 2, 2)) }
                    Snackbar { Text(stringResource(R.string.updates_batch_partial, 1, 2, "the system rejected it")) }
                    Snackbar { Text(stringResource(R.string.uninstaller_unavailable)) }
                    Snackbar { Text(stringResource(R.string.no_app_found)) }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "113-failure-reasons", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113FailureReasons() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Snackbar { Text(stringResource(R.string.install_failure_incompatible)) }
                    Snackbar { Text(stringResource(R.string.install_failure_storage)) }
                    Snackbar { Text(stringResource(R.string.install_failure_conflict)) }
                    Snackbar { Text(stringResource(R.string.install_failure_unknown)) }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "114-tv-updates", device = TV, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114TvUpdates() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Blue) {
                val destinations =
                    listOf(
                        TvDestination(stringResource(R.string.nav_home)) { IconHome() },
                        TvDestination(stringResource(R.string.nav_search)) { IconSearch() },
                        TvDestination(stringResource(R.string.tv_updates_with_count, 3)) { IconDownload() },
                        TvDestination(stringResource(R.string.nav_library)) { IconPackage() },
                        TvDestination(stringResource(R.string.nav_sources)) { IconProvider() },
                    )
                TvAppFrame(
                    destinations = destinations,
                    selected = 2,
                    onSelect = {},
                ) {
                    TvStoreUpdatesScreen(state = TvUpdatesUiState())
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "115-tv-search", device = TV, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115TvSearch() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Blue) {
                Box(Modifier.fillMaxSize().background(TvMaterialTheme.colorScheme.background)) {
                    TvStoreSearchScreen(state = TvSearchUiState(query = ""))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "116-tv-detail", device = TV, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116TvDetail() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Blue) {
                Box(Modifier.fillMaxSize().background(TvMaterialTheme.colorScheme.background)) {
                    TvStoreDetailScreen(
                        state =
                            TvDetailUiState(
                                app =
                                    SAMPLE_AEGIS.copy(
                                        summary = "",
                                        description = "",
                                        screenshots = listOf("https://example.com/tv-shot.png"),
                                        versionName = "3.4.1",
                                        versionCode = 341,
                                    ),
                                installedIcon = SAMPLE_ICONS[SAMPLE_AEGIS.packageName],
                            ),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "117-tv-library-empty", device = TV, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117TvLibraryEmpty() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Blue) {
                Box(Modifier.fillMaxSize().background(TvMaterialTheme.colorScheme.background)) {
                    TvStoreLibraryScreen(
                        state =
                            TvLibraryUiState(
                                apps = emptyList(),
                                filter = SourceFilter.FDROID,
                                counts = mapOf(SourceFilter.ALL to 1, SourceFilter.FDROID to 0),
                                hasLoaded = true,
                            ),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "118-tv-updates-list", device = TV, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118TvUpdatesList() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Blue) {
                Box(Modifier.fillMaxSize().background(TvMaterialTheme.colorScheme.background)) {
                    TvStoreUpdatesScreen(
                        state =
                            TvUpdatesUiState(
                                updates = listOf(SAMPLE_AEGIS.copy(versionName = "3.4.1", versionCode = 341)),
                                installedIcons = SAMPLE_ICONS,
                                installedInfos =
                                    mapOf(
                                        SAMPLE_AEGIS.packageName to
                                            InstalledInfo(
                                                packageName = SAMPLE_AEGIS.packageName,
                                                name = SAMPLE_AEGIS.name,
                                                versionName = "3.4.0",
                                                versionCode = 340,
                                            ),
                                    ),
                            ),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "119-permissions-user-data-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119PermissionsUserDataA() {
        PermissionsTranslatePreview(
            listOf(
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.ACCESS_COARSE_LOCATION",
                "android.permission.ACCESS_BACKGROUND_LOCATION",
                "android.permission.ACCESS_MEDIA_LOCATION",
                "android.permission.CAMERA",
                "android.permission.RECORD_AUDIO",
                "android.permission.READ_CONTACTS",
                "android.permission.WRITE_CONTACTS",
            ),
        )
    }

    @PreviewTest
    @Preview(name = "120-permissions-user-data-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview120PermissionsUserDataB() {
        PermissionsTranslatePreview(
            listOf(
                "android.permission.GET_ACCOUNTS",
                "android.permission.READ_CALL_LOG",
                "android.permission.READ_PHONE_STATE",
                "android.permission.CALL_PHONE",
                "android.permission.READ_SMS",
                "android.permission.READ_CALENDAR",
                "android.permission.MANAGE_EXTERNAL_STORAGE",
                "android.permission.READ_EXTERNAL_STORAGE",
            ),
        )
    }

    @PreviewTest
    @Preview(name = "121-permissions-user-data-c", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview121PermissionsUserDataC() {
        PermissionsTranslatePreview(
            listOf(
                "android.permission.READ_MEDIA_IMAGES",
                "android.permission.READ_MEDIA_AUDIO",
                "android.permission.BODY_SENSORS",
                "android.permission.ACTIVITY_RECOGNITION",
                "android.permission.health.READ_HEART_RATE",
                "android.permission.BLUETOOTH_SCAN",
                "android.permission.QUERY_ALL_PACKAGES",
                "android.permission.PACKAGE_USAGE_STATS",
            ),
        )
    }

    @PreviewTest
    @Preview(name = "122-permissions-user-data-d", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview122PermissionsUserDataD() {
        PermissionsTranslatePreview(
            listOf(
                "android.permission.SYSTEM_ALERT_WINDOW",
                "android.permission.REQUEST_INSTALL_PACKAGES",
                "android.permission.BIND_ACCESSIBILITY_SERVICE",
                "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
                "android.permission.BIND_DEVICE_ADMIN",
                "android.permission.WRITE_SETTINGS",
                "android.permission.READ_LOGS",
                "com.google.android.gms.permission.AD_ID",
            ),
        )
    }

    @PreviewTest
    @Preview(name = "123-permissions-capability-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview123PermissionsCapabilityA() {
        PermissionsTranslatePreview(
            listOf(
                "android.permission.INTERNET",
                "android.permission.BLUETOOTH_CONNECT",
                "android.permission.NFC",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.CHANGE_WIFI_STATE",
                "android.permission.BIND_VPN_SERVICE",
                "android.permission.USE_FULL_SCREEN_INTENT",
                "android.permission.SCHEDULE_EXACT_ALARM",
            ),
        )
    }

    @PreviewTest
    @Preview(name = "124-permissions-capability-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview124PermissionsCapabilityB() {
        PermissionsTranslatePreview(
            listOf(
                "android.permission.RECEIVE_BOOT_COMPLETED",
                "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
                "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
                "android.permission.MODIFY_AUDIO_SETTINGS",
                "android.permission.READ_SYNC_SETTINGS",
                "android.permission.INSTALL_SHORTCUT",
                "android.permission.USE_BIOMETRIC",
                "com.android.vending.BILLING",
            ),
        )
    }

    @PreviewTest
    @Preview(name = "125-permissions-routine-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview125PermissionsRoutineA() {
        PermissionsTranslatePreview(
            listOf(
                "android.permission.WAKE_LOCK",
                "android.permission.VIBRATE",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.ACCESS_WIFI_STATE",
                "android.permission.FLASHLIGHT",
                "android.permission.SET_WALLPAPER",
                "android.permission.REORDER_TASKS",
            ),
        )
    }

    @PreviewTest
    @Preview(name = "126-permissions-routine-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview126PermissionsRoutineB() {
        PermissionsTranslatePreview(
            listOf(
                "android.permission.HIGH_SAMPLING_RATE_SENSORS",
                "com.android.vending.CHECK_LICENSE",
                "com.example.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
                "com.google.android.c2dm.permission.RECEIVE",
                "com.google.android.finsky.permission.BIND_GET_INSTALL_REFERRER_SERVICE",
                "com.example.app.permission.CUSTOM_SYNC",
            ),
        )
    }

    @PreviewTest
    @Preview(name = "127-trackers", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview127Trackers() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    AppTrackersSection(trackers = emptyList())
                    AppTrackersSection(
                        trackers =
                            listOf(
                                AppTracker(
                                    name = "Google Firebase Analytics",
                                    categories = listOf("Analytics"),
                                ),
                            ),
                    )
                    AppTrackersSection(
                        trackers =
                            listOf(
                                AppTracker(
                                    name = "Google Firebase Analytics",
                                    categories = listOf("Analytics"),
                                ),
                                AppTracker(
                                    name = "AppsFlyer",
                                    categories = listOf("Analytics", "Advertisement"),
                                ),
                            ),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "128-filtered-reason-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview128FilteredReasonSnackbars() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Snackbar {
                        Text(
                            stringResource(
                                R.string.filtered_reason_not_reproducible,
                                "Logseq",
                                "F-Droid",
                            ),
                        )
                    }
                    Snackbar {
                        Text(
                            stringResource(
                                R.string.filtered_reason_target_sdk,
                                "Old App",
                                "F-Droid",
                                34,
                            ),
                        )
                    }
                    Snackbar {
                        Text(
                            stringResource(
                                R.string.filtered_reason_not_reproducible_and_target_sdk,
                                "Old App",
                                "IzzyOnDroid",
                                33,
                            ),
                        )
                    }
                    Snackbar {
                        Text(
                            stringResource(
                                R.string.filtered_reason_unsupported_abi,
                                "X86 Tool",
                                "F-Droid",
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionsTranslatePreview(permissions: List<String>) {
    DynamicTheme(darkTheme = true) {
        AppScaffold(topBar = {}) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                AppPermissionsSection(permissions = permissions)
            }
        }
    }
}

private val SAMPLE_CALC =
    UnifiedApp(
        packageName = "com.vayunmathur.calculator",
        source = AppSource.MODERN_APPS,
        name = "Calculator",
        summary = "Scientific calculator with graphing and history",
        author = "Vayun Mathur",
        versionName = "1.8.0",
        versionCode = 180,
    )

private val SAMPLE_MAPS =
    UnifiedApp(
        packageName = "com.vayunmathur.maps",
        source = AppSource.MODERN_APPS,
        name = "Maps",
        summary = "Offline vector maps with navigation",
        author = "Vayun Mathur",
        versionName = "1.8.0",
        versionCode = 180,
    )

private val SAMPLE_AEGIS =
    UnifiedApp(
        packageName = "com.beemdevelopment.aegis",
        source = AppSource.FDROID,
        name = "Aegis Authenticator",
        summary = "Two-factor authentication vault",
        author = "Beem Development",
    )

private val SAMPLE_IZZY =
    UnifiedApp(
        packageName = "org.izzy.sample",
        source = AppSource.IZZY,
        name = "Izzy Sample",
        summary = "Reproducible build sample",
        author = "Izzy Community",
    )

private val SAMPLE_ACCRESCENT =
    UnifiedApp(
        packageName = "app.accrescent.sample",
        source = AppSource.ACCRESCENT,
        name = "Accrescent Sample",
        summary = "Developer-signed sample",
        author = "Accrescent Team",
    )

private val SAMPLE_PROP =
    UnifiedApp(
        packageName = "com.whatsapp",
        source = AppSource.PROPRIETARY,
        name = "WhatsApp",
        summary = "Messaging and calling",
        author = "WhatsApp LLC",
    )

private val SAMPLE_PLAY =
    UnifiedApp(
        packageName = "com.agilebits.onepassword",
        source = AppSource.PROPRIETARY,
        name = "1Password",
        summary = "Password manager",
        author = "AgileBits",
        isExpandedProprietary = true,
    )

private val SAMPLE_FACE =
    UnifiedApp(
        packageName = "com.vayunmathur.watchface.classic",
        source = AppSource.WATCH_FACES,
        name = "Classic Face",
        summary = "Analog watch face",
        author = "Vayun Mathur",
    )

private val SAMPLE_ICONS: Map<String, Drawable> =
    mapOf(
        SAMPLE_CALC.packageName to swatch(0xFF6D5BD0, 0xFF2E2467),
        SAMPLE_MAPS.packageName to swatch(0xFF2E9E63, 0xFF0F4630),
        SAMPLE_AEGIS.packageName to swatch(0xFF3A6EA5, 0xFF17324D),
        SAMPLE_IZZY.packageName to swatch(0xFF4F7A4F, 0xFF1D3A1D),
        SAMPLE_ACCRESCENT.packageName to swatch(0xFF7B4E9D, 0xFF351D4A),
        SAMPLE_PROP.packageName to swatch(0xFF258B4E, 0xFF0F3E22),
        SAMPLE_PLAY.packageName to swatch(0xFF1A73E8, 0xFF0B2E5C),
        SAMPLE_FACE.packageName to swatch(0xFFB07A2A, 0xFF4C3312),
    )
