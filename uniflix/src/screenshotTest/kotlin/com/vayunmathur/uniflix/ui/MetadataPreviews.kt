package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconMovie
import com.vayunmathur.library.ui.IconTv
import com.vayunmathur.library.util.BottomBarItem
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.uniflix.Route
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.data.UserList
import com.vayunmathur.uniflix.data.UserListItem
import com.vayunmathur.uniflix.domain.MediaDetail
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.platform.AddonRow
import com.vayunmathur.uniflix.platform.DetailUiState
import com.vayunmathur.uniflix.platform.HomeUiState
import com.vayunmathur.uniflix.platform.SearchUiState
import com.vayunmathur.uniflix.ui.dialogs.AddAddonDialog

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Tablet-shaped: 800dp wide, past the 600dp medium breakpoint. */
private const val TABLET = "spec:width=800dp,height=1280dp,dpi=240"

/**
 * Store listing images for `:uniflix`, rendered from Compose previews instead
 * of from an instrumented test on a device.
 *
 * `./gradlew :uniflix:metadata` renders these and copies the PNGs into
 * `metadata_data/photos/uniflix/`, where `release.sh` picks them up.
 *
 * Each preview needs @PreviewTest as well as @Preview, must be a class
 * member (not top-level), and everything must be a literal — no ViewModel,
 * no database, no device.
 */
class MetadataPreviews {

    @PreviewTest
    @Preview(name = "1-addons", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1AddonsEmpty() {
        DynamicTheme(darkTheme = true) {
            AddonsContent(
                rows = emptyList(),
                adding = false,
                refreshing = false,
                onBack = {},
                onAddClick = {},
                onImportJsClick = {},
                onToggle = {},
                onSetDefault = {},
                onClearDefault = {},
                onMoveUp = {},
                onMoveDown = {},
                onRemove = {},
                onRefresh = {},
                onRefreshAll = {},
                onOpenDetail = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-addons-list", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2AddonsList() {
        DynamicTheme(darkTheme = true) {
            AddonsContent(
                rows = listOf(
                    AddonRow(
                        entity = AddonEntity(
                            dbId = 1,
                            manifestUrl = "https://example.com/manifest.json",
                            baseUrl = "https://example.com",
                            addonId = "example.streams",
                            name = "Example Streams",
                            version = "1.2.0",
                            enabled = true,
                            priority = 0,
                            updatedAt = 0L,
                        ),
                        isDefault = true,
                    ),
                    AddonRow(
                        entity = AddonEntity(
                            dbId = 2,
                            manifestUrl = "https://other.example/manifest.json",
                            baseUrl = "https://other.example",
                            addonId = "other.streams",
                            name = "Other Streams",
                            version = "0.9.1",
                            enabled = false,
                            priority = 1,
                            lastError = "Could not reach https://other.example",
                            updatedAt = 0L,
                        ),
                        isDefault = false,
                    ),
                ),
                adding = false,
                refreshing = false,
                onBack = {},
                onAddClick = {},
                onImportJsClick = {},
                onToggle = {},
                onSetDefault = {},
                onClearDefault = {},
                onMoveUp = {},
                onMoveDown = {},
                onRemove = {},
                onRefresh = {},
                onRefreshAll = {},
                onOpenDetail = {},
            )
        }
    }

    private val movies = listOf(
        MediaItem(tmdbId = 101, mediaType = MediaType.MOVIE, title = "The Example Film", year = 2024, voteAverage = 8.1),
        MediaItem(tmdbId = 102, mediaType = MediaType.MOVIE, title = "A Second Feature", year = 2023, voteAverage = 7.4),
        MediaItem(tmdbId = 103, mediaType = MediaType.MOVIE, title = "The Third Picture", year = 2022, voteAverage = 7.9),
    )

    private val series = listOf(
        MediaItem(tmdbId = 201, mediaType = MediaType.TV, title = "Example Series", year = 2024, voteAverage = 8.6),
        MediaItem(tmdbId = 202, mediaType = MediaType.TV, title = "Another Series", year = 2021, voteAverage = 7.8),
    )

    private val addonRow = AddonRow(
        entity = AddonEntity(
            dbId = 1,
            manifestUrl = "https://example.com/manifest.json",
            baseUrl = "https://example.com",
            addonId = "example.streams",
            name = "Example Streams",
            version = "1.2.0",
            enabled = true,
            priority = 0,
            updatedAt = 0L,
        ),
        isDefault = true,
    )

    @PreviewTest
    @Preview(name = "3-home", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Home() {
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                state = HomeUiState(
                    trendingMovies = movies,
                    trendingTv = series,
                    topMovies = movies,
                    topTv = series,
                ),
                onOpenDetail = {},
                onOpenSearch = {},
                onOpenAddons = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-movies", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Movies() {
        DynamicTheme(darkTheme = true) {
            MediaGridScreen(title = "Movies", loading = false, items = movies, onBack = {}, onOpenDetail = {})
        }
    }

    @PreviewTest
    @Preview(name = "5-series", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Series() {
        DynamicTheme(darkTheme = true) {
            MediaGridScreen(title = "Series", loading = false, items = series, onBack = {}, onOpenDetail = {})
        }
    }

    @PreviewTest
    @Preview(name = "6-search", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Search() {
        DynamicTheme(darkTheme = true) {
            SearchScreen(
                state = SearchUiState(query = "example", results = movies + series),
                onQueryChange = {},
                onBack = {},
                onOpenDetail = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7Detail() {
        DynamicTheme(darkTheme = true) {
            DetailContent(
                state = DetailUiState(
                    detail = MediaDetail(
                        tmdbId = 101,
                        mediaType = MediaType.MOVIE,
                        title = "The Example Film",
                        year = 2024,
                        overview = "An example film used for the detail capture.",
                        voteAverage = 8.1,
                        runtimeMinutes = 112,
                        recommendations = movies,
                    ),
                ),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-watch", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8Watch() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                WatchTopBar(
                    title = "The Example Film",
                    serverLabel = "Example Streams",
                    servers = listOf("Example Streams"),
                    onSelectServer = {},
                    videoHeights = listOf(1080, 720),
                    selectedHeight = null,
                    onSelectHeight = {},
                    subtitles = emptyList(),
                    selectedSubtitle = null,
                    onSelectSubtitle = {},
                    onBack = {},
                    onAnyMenuOpen = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "9-lists", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9Lists() {
        DynamicTheme(darkTheme = true) {
            ListsContent(
                lists = listOf(
                    UserList(id = 1, name = "Weekend picks", createdAt = 0L) to listOf(
                        UserListItem(id = 1, listId = 1, tmdbId = 101, mediaType = "movie", title = "The Example Film", posterPath = null),
                    ),
                ),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "10-continue-watching", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10ContinueWatching() {
        DynamicTheme(darkTheme = true) {
            ContinueWatchingContent(
                entries = listOf(
                    ContinueWatchingEntry(
                        key = "movie:101",
                        tmdbId = 101,
                        mediaType = "movie",
                        title = "The Example Film",
                        posterPath = null,
                        positionMs = 1_800_000L,
                        durationMs = 6_720_000L,
                        updatedAt = 0L,
                    ),
                ),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-addon-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11AddonDetail() {
        DynamicTheme(darkTheme = true) {
            AddonDetailContent(row = addonRow, onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "13-addon-detail-js-signed-in", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview13AddonDetailJsSignedIn() {
        DynamicTheme(darkTheme = true) {
            AddonDetailContent(
                row = AddonRow(
                    entity = AddonEntity(
                        dbId = 3,
                        manifestUrl = "js:com.vayunmathur.uniflix.netflix",
                        baseUrl = "",
                        addonId = "com.vayunmathur.uniflix.netflix",
                        name = "Netflix",
                        version = "0.3.0",
                        enabled = true,
                        priority = 0,
                        kind = "js",
                        configJson = """{"username":"viewer@example.com","masterToken":"fixture-session","viewableId":"80000001"}""",
                        updatedAt = 0L,
                    ),
                    isDefault = false,
                ),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "14-tablet-addons-list", device = TABLET, group = "tablet", showSystemUi = true)
    @Composable
    fun Preview14TabletAddonsList() {
        DynamicTheme(darkTheme = true) {
            AddonsContent(
                rows = listOf(
                    AddonRow(
                        entity = AddonEntity(
                            dbId = 1,
                            manifestUrl = "https://example.com/manifest.json",
                            baseUrl = "https://example.com",
                            addonId = "example.streams",
                            name = "Example Streams",
                            version = "1.2.0",
                            enabled = true,
                            priority = 0,
                            updatedAt = 0L,
                        ),
                        isDefault = true,
                    ),
                    AddonRow(
                        entity = AddonEntity(
                            dbId = 2,
                            manifestUrl = "https://other.example/manifest.json",
                            baseUrl = "https://other.example",
                            addonId = "other.streams",
                            name = "Other Streams",
                            version = "0.9.1",
                            enabled = false,
                            priority = 1,
                            lastError = "Could not reach https://other.example",
                            updatedAt = 0L,
                        ),
                        isDefault = false,
                    ),
                    AddonRow(
                        entity = AddonEntity(
                            dbId = 3,
                            manifestUrl = "js:com.vayunmathur.uniflix.netflix",
                            baseUrl = "",
                            addonId = "com.vayunmathur.uniflix.netflix",
                            name = "Netflix",
                            version = "0.3.0",
                            enabled = true,
                            priority = 2,
                            kind = "js",
                            configJson = """{"username":"viewer@example.com"}""",
                            updatedAt = 0L,
                        ),
                        isDefault = false,
                    ),
                ),
                adding = false,
                refreshing = false,
                onBack = {},
                onAddClick = {},
                onImportJsClick = {},
                onToggle = {},
                onSetDefault = {},
                onClearDefault = {},
                onMoveUp = {},
                onMoveDown = {},
                onRemove = {},
                onRefresh = {},
                onRefreshAll = {},
                onOpenDetail = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "15-tablet-addon-detail-js", device = TABLET, group = "tablet", showSystemUi = true)
    @Composable
    fun Preview15TabletAddonDetailJs() {
        DynamicTheme(darkTheme = true) {
            AddonDetailContent(
                row = AddonRow(
                    entity = AddonEntity(
                        dbId = 3,
                        manifestUrl = "js:com.vayunmathur.uniflix.netflix",
                        baseUrl = "",
                        addonId = "com.vayunmathur.uniflix.netflix",
                        name = "Netflix",
                        version = "0.3.0",
                        enabled = true,
                        priority = 0,
                        kind = "js",
                        configJson = """{"username":"viewer@example.com","viewableId":"80000001"}""",
                        lastError = "Sign-in failed: check your password",
                        updatedAt = 0L,
                    ),
                    isDefault = false,
                ),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "16-tablet-movies", device = TABLET, group = "tablet", showSystemUi = true)
    @Composable
    fun Preview16TabletMovies() {
        DynamicTheme(darkTheme = true) {
            MediaGridScreen(title = "Movies", loading = false, items = movies, onBack = {}, onOpenDetail = {})
        }
    }

    @PreviewTest
    @Preview(name = "12-add-addon-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12AddAddonDialog() {
        DynamicTheme(darkTheme = true) {
            AddAddonDialog(adding = false, onDismiss = {}, onConfirm = {}, onImportJs = {})
        }
    }

    @PreviewTest
    @Preview(name = "19-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview19Loading() {
        DynamicTheme(darkTheme = true) {
            val backStack = rememberNavBackStack<Route>(Route.Loading)
            val tabs = listOf(
                BottomBarItem("Home", Route.Home) { IconHome() },
                BottomBarItem("Movies", Route.Movies) { IconMovie() },
                BottomBarItem("Series", Route.Series) { IconTv() },
                BottomBarItem("Lists", Route.Lists) { IconList() },
                BottomBarItem("History", Route.ContinueWatching) { IconHistory() },
            )
            MainNavigation(
                backStack,
                bottomBar = { BottomNavBar(backStack, tabs, Route.Home) },
            ) {
                entry<Route.Loading>(metadata = LoadingPage()) {
                    UniflixLoadingScreen(onOpenSearch = {}, onOpenAddons = {})
                }
            }
        }
    }
}

@Preview(name = "17-addons-list-js-signed-in", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview17AddonsListJsSignedIn() {
        DynamicTheme(darkTheme = true) {
            AddonsContent(
                rows = listOf(
                    AddonRow(
                        entity = AddonEntity(
                            dbId = 3,
                            manifestUrl = "js:com.vayunmathur.uniflix.netflix",
                            baseUrl = "",
                            addonId = "com.vayunmathur.uniflix.netflix",
                            name = "Netflix",
                            version = "0.3.0",
                            enabled = true,
                            priority = 0,
                            kind = "js",
                            configJson = """{"username":"viewer@example.com","masterToken":"fixture-session","viewableId":"80000001"}""",
                            updatedAt = 0L,
                        ),
                        isDefault = true,
                    ),
                    AddonRow(
                        entity = AddonEntity(
                            dbId = 4,
                            manifestUrl = "js:com.vayunmathur.uniflix.disneyplus",
                            baseUrl = "",
                            addonId = "com.vayunmathur.uniflix.disneyplus",
                            name = "Disney+",
                            version = "0.2.0",
                            enabled = true,
                            priority = 1,
                            kind = "js",
                            configJson = """{"username":"viewer@example.com"}""",
                            lastError = "Sign-in failed: the server replied 401 with a long " +
                                "explanation that the saved session has expired and the " +
                                "account needs to sign in again before playback can continue.",
                            updatedAt = 0L,
                        ),
                        isDefault = false,
                    ),
                ),
                adding = false,
                refreshing = false,
                onBack = {},
                onAddClick = {},
                onImportJsClick = {},
                onToggle = {},
                onSetDefault = {},
                onClearDefault = {},
                onMoveUp = {},
                onMoveDown = {},
                onRemove = {},
                onRefresh = {},
                onRefreshAll = {},
                onOpenDetail = {},
            )
        }
    }

@Preview(name = "18-addon-detail-js-long-error", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview18AddonDetailJsLongError() {
        DynamicTheme(darkTheme = true) {
            AddonDetailContent(
                row = AddonRow(
                    entity = AddonEntity(
                        dbId = 4,
                        manifestUrl = "js:com.vayunmathur.uniflix.disneyplus",
                        baseUrl = "",
                        addonId = "com.vayunmathur.uniflix.disneyplus",
                        name = "Disney+",
                        version = "0.2.0",
                        enabled = true,
                        priority = 1,
                        kind = "js",
                        configJson = """{"username":"viewer@example.com","cookie":"fixture-session"}""",
                        lastError = "Sign-in failed: the server replied 401 with a long " +
                            "explanation that the saved session has expired and the " +
                            "account needs to sign in again before playback can continue.",
                        updatedAt = 0L,
                    ),
                    isDefault = false,
                ),
                onBack = {},
            )
        }
    }
