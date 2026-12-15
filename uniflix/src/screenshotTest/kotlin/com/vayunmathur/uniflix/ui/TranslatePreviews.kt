package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.tv.MaTvTheme
import com.vayunmathur.library.tv.TvAccent
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvEmptyState
import com.vayunmathur.library.tv.TvListRow
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.data.UserList
import com.vayunmathur.uniflix.domain.Episode
import com.vayunmathur.uniflix.domain.MediaDetail
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.domain.SeasonSummary
import com.vayunmathur.uniflix.platform.AddonRow
import com.vayunmathur.uniflix.platform.DetailUiState
import com.vayunmathur.uniflix.platform.HomeUiState
import com.vayunmathur.uniflix.platform.SearchUiState
import com.vayunmathur.uniflix.ui.dialogs.AddAddonDialog
import com.vayunmathur.uniflix.ui.dialogs.AddToListPickerDialog
import com.vayunmathur.uniflix.ui.tv.ContinueEntryCard
import com.vayunmathur.uniflix.ui.tv.TvAddonCard
import com.vayunmathur.uniflix.ui.tv.TvAddonDetailContent
import com.vayunmathur.uniflix.ui.tv.TvEpisodeCard
import com.vayunmathur.uniflix.ui.tv.TvSeasonRow
import com.vayunmathur.uniflix.ui.tv.TvWatchOverlay
import com.vayunmathur.uniflix.ui.tv.typeName

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val PHONE_LANDSCAPE = "spec:width=891dp,height=411dp,dpi=420"
private const val EXPANDED = "spec:width=900dp,height=1200dp,dpi=240"
private const val TV = "spec:width=960dp,height=540dp,dpi=320"
private const val TV_TALL = "spec:width=960dp,height=1100dp,dpi=320"

/**
 * Non-store screenshot captures (`group = "translate"`) covering empty states,
 * dialogs, errors, player controls, snackbars, and TV states so every
 * translatable string in `:uniflix` has an exact red-box entry in
 * `metadata_data/photos/uniflix/strings.json`.
 */
class TranslatePreviews {

    private val series = listOf(
        MediaItem(
            tmdbId = 201,
            mediaType = MediaType.TV,
            title = "Example Series",
            year = 2024,
            voteAverage = 8.6,
        ),
        MediaItem(
            tmdbId = 202,
            mediaType = MediaType.TV,
            title = "Another Series",
            year = 2021,
            voteAverage = 7.8,
        ),
    )

    private val jsMaxRow = AddonRow(
        entity = AddonEntity(
            dbId = 5,
            manifestUrl = "js:com.vayunmathur.uniflix.max",
            baseUrl = "",
            addonId = "com.vayunmathur.uniflix.max",
            name = "Max",
            version = "0.2.0",
            enabled = true,
            priority = 0,
            kind = "js",
            configJson = """{"username":"viewer@example.com"}""",
            updatedAt = 0L,
        ),
        isDefault = false,
    )

    private val netflixSignedInRow = AddonRow(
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
    )

    @PreviewTest
    @Preview(name = "90-home-top-series", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90HomeTopSeries() {
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                state = HomeUiState(topTv = series),
                onOpenDetail = {},
                onOpenSearch = {},
                onOpenAddons = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SearchEmpty() {
        DynamicTheme(darkTheme = true) {
            SearchScreen(
                state = SearchUiState(query = "nonexistent", results = emptyList()),
                onQueryChange = {},
                onBack = {},
                onOpenDetail = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-continue-watching-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ContinueWatchingEmpty() {
        DynamicTheme(darkTheme = true) {
            ContinueWatchingContent(
                entries = emptyList(),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-lists-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93ListsEmpty() {
        DynamicTheme(darkTheme = true) {
            ListsContent(
                lists = emptyList(),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-lists-rename-and-empty-item", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94ListsRenameAndEmptyItem() {
        DynamicTheme(darkTheme = true) {
            ListsContent(
                lists = listOf(
                    UserList(id = 1, name = "Weekend picks", createdAt = 0L) to emptyList(),
                ),
                onBack = {},
                initialRenamingId = 1L,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-add-to-list-picker-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95AddToListPickerEmpty() {
        DynamicTheme(darkTheme = true) {
            AddToListPickerDialog(
                lists = emptyList(),
                onDismiss = {},
                onAddToList = {},
                onCreateListAndAdd = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-add-addon-dialog-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96AddAddonDialogLoading() {
        DynamicTheme(darkTheme = true) {
            AddAddonDialog(
                adding = true,
                onDismiss = {},
                onConfirm = {},
                onImportJs = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-addon-detail-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97AddonDetailNotFound() {
        DynamicTheme(darkTheme = true) {
            AddonDetailContent(
                row = null,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-addon-detail-signing-in", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98AddonDetailSigningIn() {
        DynamicTheme(darkTheme = true) {
            AddonDetailContent(
                row = jsMaxRow,
                onBack = {},
                signingIn = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-detail-series-and-notes", device = EXPANDED, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DetailSeriesAndNotes() {
        DynamicTheme(darkTheme = true) {
            DetailContent(
                state = DetailUiState(
                    detail = MediaDetail(
                        tmdbId = 201,
                        mediaType = MediaType.TV,
                        title = "Example Series",
                        year = 2024,
                        overview = "An example TV series for screenshot coverage.",
                        voteAverage = 8.6,
                        seasons = listOf(SeasonSummary(seasonNumber = 1, name = "Season 1", episodeCount = 8)),
                    ),
                    selectedSeason = 1,
                    episodes = listOf(
                        Episode(
                            seasonNumber = 1,
                            episodeNumber = 1,
                            name = "Pilot",
                            overview = "The series begins.",
                        ),
                    ),
                    providerMissing = true,
                ),
                onBack = {},
                notesSection = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.title_notes),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        OutlinedTextField(
                            value = "",
                            onValueChange = {},
                            label = { Text(stringResource(R.string.add_a_note)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = {}, enabled = false) {
                            Text(stringResource(R.string.save_note))
                        }
                    }
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-watch-no-addons", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100WatchNoAddons() {
        DynamicTheme(darkTheme = true) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                WatchNoAddonsPanel(onOpenAddons = {}, onBack = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "101-watch-controls-playing", device = PHONE_LANDSCAPE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101WatchControlsPlaying() {
        DynamicTheme(darkTheme = true) {
            val playerState = rememberFixturePlayerState(playing = true)
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                WatchTopBar(
                    title = "The Example Film",
                    serverLabel = "Example Streams",
                    servers = listOf("Example Streams", "Backup Streams"),
                    onSelectServer = {},
                    videoHeights = listOf(1080, 720),
                    selectedHeight = null,
                    onSelectHeight = {},
                    subtitles = emptyList(),
                    selectedSubtitle = null,
                    onSelectSubtitle = {},
                    onBack = {},
                    audioTracks = listOf(
                        AudioTrackOption("0:0:1", "English", "en", "English", 0, 0),
                        AudioTrackOption("0:1:2", "Spanish", "es", "Spanish", 0, 1),
                    ),
                    selectedAudioTrack = null,
                    onSelectAudioTrack = {},
                    onAnyMenuOpen = {},
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                )
                WatchBottomBar(
                    playerState = playerState,
                    isFullscreen = false,
                    onFullscreenChange = {},
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "102-watch-controls-fullscreen", device = PHONE_LANDSCAPE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102WatchControlsFullscreen() {
        DynamicTheme(darkTheme = true) {
            val playerState = rememberFixturePlayerState(playing = false)
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                WatchBottomBar(
                    playerState = playerState,
                    isFullscreen = true,
                    onFullscreenChange = {},
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "103-arkose-challenges", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103ArkoseChallenges() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.stream_addons), onNavigateBack = {}) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ArkoseChallengeCard(
                        ready = false,
                        errorText = stringResource(R.string.arkose_security_check_unavailable),
                        canRetry = false,
                        onRetry = {},
                        onDismiss = {},
                    )
                    ArkoseChallengeCard(
                        ready = true,
                        errorText = stringResource(R.string.arkose_security_check_timed_out),
                        canRetry = true,
                        onRetry = {},
                        onDismiss = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "104-addons-error-cards", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104AddonsErrorCards() {
        DynamicTheme(darkTheme = true) {
            val failedNoMsg = stringResource(R.string.addon_failed_no_message)
            val arkoseNoToken = stringResource(R.string.arkose_security_check_no_token)
            val arkoseNeedsCheck = stringResource(R.string.arkose_needs_security_check)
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
                            lastError = failedNoMsg,
                            updatedAt = 0L,
                        ),
                        isDefault = true,
                    ),
                    AddonRow(
                        entity = AddonEntity(
                            dbId = 2,
                            manifestUrl = "js:com.vayunmathur.uniflix.max",
                            baseUrl = "",
                            addonId = "com.vayunmathur.uniflix.max",
                            name = "Max",
                            version = "0.2.0",
                            enabled = true,
                            priority = 1,
                            kind = "js",
                            lastError = arkoseNoToken,
                            updatedAt = 0L,
                        ),
                        isDefault = false,
                    ),
                    AddonRow(
                        entity = AddonEntity(
                            dbId = 3,
                            manifestUrl = "js:com.vayunmathur.uniflix.disneyplus",
                            baseUrl = "",
                            addonId = "com.vayunmathur.uniflix.disneyplus",
                            name = "Disney+",
                            version = "0.2.0",
                            enabled = true,
                            priority = 2,
                            kind = "js",
                            lastError = arkoseNeedsCheck,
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
    @Preview(name = "105-addons-snackbars-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105AddonsSnackbarsA() {
        DynamicTheme(darkTheme = true) {
            SnackbarMessagesScreen(
                messages = listOf(
                    stringResource(R.string.addon_added, "Example Streams"),
                    stringResource(R.string.addon_added_versioned, "Example Streams", "1.2.0"),
                    stringResource(R.string.addon_updated, "Example Streams"),
                    stringResource(R.string.addon_updated_versioned, "Example Streams", "1.2.0"),
                    stringResource(R.string.addons_refreshed, 3),
                    stringResource(R.string.addons_refresh_failed, 1, 3),
                    stringResource(R.string.addon_reimport_js, "Netflix"),
                    stringResource(R.string.addon_refreshed, "Example Streams"),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "106-addons-snackbars-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106AddonsSnackbarsB() {
        DynamicTheme(darkTheme = true) {
            SnackbarMessagesScreen(
                messages = listOf(
                    stringResource(R.string.addon_no_longer_installed, "Example Streams"),
                    stringResource(R.string.addon_reachable, "Example Streams"),
                    stringResource(R.string.addon_works, "Example Streams", "OK"),
                    stringResource(R.string.signed_out_of, "Netflix"),
                    stringResource(R.string.signed_in_to, "Netflix"),
                    stringResource(R.string.diagnostics_copied),
                    stringResource(R.string.no_file_picker),
                    stringResource(R.string.arkose_security_check_cancelled),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "107-tv-home-and-cards", device = TV, group = "translate")
    @Composable
    fun Preview107TvHomeAndCards() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                Box(Modifier.fillMaxSize().background(Color(0xFF17191F))) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.tv.material3.Text(
                                text = stringResource(R.string.watchlist),
                                style = androidx.tv.material3.MaterialTheme.typography.headlineSmall,
                                color = androidx.tv.material3.MaterialTheme.colorScheme.onSurface,
                            )
                            TvButton(text = stringResource(R.string.see_all), onClick = {})
                        }
                        TvSeasonRow(
                            seasons = listOf(SeasonSummary(seasonNumber = 1, name = "", episodeCount = 8)),
                            selectedSeason = 1,
                            onSelectSeason = {},
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Box(Modifier.weight(1f)) {
                                ContinueEntryCard(
                                    entry = ContinueWatchingEntry(
                                        key = "tv:201:1:3",
                                        tmdbId = 201,
                                        mediaType = "tv",
                                        title = "Example Series",
                                        posterPath = null,
                                        season = 1,
                                        episode = 3,
                                        positionMs = 900_000L,
                                        durationMs = 2_700_000L,
                                        updatedAt = 0L,
                                    ),
                                    onResume = {},
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1.5f),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                TvEpisodeCard(
                                    episode = Episode(
                                        seasonNumber = 1,
                                        episodeNumber = 1,
                                        name = "Pilot",
                                        overview = "The series begins.",
                                    ),
                                    progress = 0.4f,
                                    onPlay = {},
                                )
                                TvAddonCard(
                                    row = AddonRow(
                                        entity = AddonEntity(
                                            dbId = 2,
                                            manifestUrl = "https://other.example/manifest.json",
                                            baseUrl = "https://other.example",
                                            addonId = "other.streams",
                                            name = "Other Streams",
                                            version = "0.9.1",
                                            enabled = false,
                                            priority = 1,
                                            updatedAt = 0L,
                                        ),
                                        isDefault = false,
                                    ),
                                    onOpenDetail = {},
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "108-tv-detail-meta", device = TV, group = "translate")
    @Composable
    fun Preview108TvDetailMeta() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                Box(Modifier.fillMaxSize().background(Color(0xFF17191F))) {
                    Column(
                        modifier = Modifier.padding(48.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        androidx.tv.material3.Text(
                            text = "The Example Film",
                            style = androidx.tv.material3.MaterialTheme.typography.headlineSmall,
                            color = androidx.tv.material3.MaterialTheme.colorScheme.onSurface,
                        )
                        androidx.tv.material3.Text(
                            text = stringResource(R.string.rating_value, 8.1),
                            style = androidx.tv.material3.MaterialTheme.typography.bodyLarge,
                            color = androidx.tv.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        androidx.tv.material3.Text(
                            text = stringResource(R.string.runtime_minutes, 112),
                            style = androidx.tv.material3.MaterialTheme.typography.bodyLarge,
                            color = androidx.tv.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        androidx.tv.material3.Text(
                            text = typeName(MediaType.MOVIE),
                            style = androidx.tv.material3.MaterialTheme.typography.bodyLarge,
                            color = androidx.tv.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TvButton(text = stringResource(R.string.add_to_my_list), onClick = {})
                            TvButton(text = stringResource(R.string.in_my_list), onClick = {})
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "109-tv-empty-states", device = TV, group = "translate")
    @Composable
    fun Preview109TvEmptyStates() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                Row(Modifier.fillMaxSize().background(Color(0xFF17191F))) {
                    Box(Modifier.weight(1f)) {
                        TvEmptyState(
                            title = stringResource(R.string.lists_empty),
                            body = stringResource(R.string.empty_list_hint),
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        TvEmptyState(
                            title = stringResource(R.string.detail_failed),
                            action = { TvButton(text = stringResource(R.string.back), onClick = {}) },
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "110-tv-watch-overlay-and-pickers", device = TV, group = "translate")
    @Composable
    fun Preview110TvWatchOverlayAndPickers() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                val playerState = rememberFixturePlayerState(playing = true)
                val playFocus = remember { FocusRequester() }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    TvWatchOverlay(
                        title = "The Example Film",
                        serverLabel = stringResource(R.string.server),
                        showServerPicker = true,
                        onOpenServerPicker = {},
                        playerState = playerState,
                        subtitleLabel = stringResource(R.string.subtitles_cc),
                        showSubtitlePicker = true,
                        onOpenSubtitlePicker = {},
                        audioLabel = stringResource(R.string.audio),
                        showAudioPicker = true,
                        onOpenAudioPicker = {},
                        qualityLabel = stringResource(R.string.quality),
                        showQualityPicker = true,
                        onOpenQualityPicker = {},
                        playFocus = playFocus,
                        onBack = {},
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 240.dp),
                    ) {
                        TvListRow(
                            headline = stringResource(R.string.subtitles_off),
                            selected = true,
                            onClick = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "111-tv-addon-detail-full", device = TV_TALL, group = "translate")
    @Composable
    fun Preview111TvAddonDetailFull() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                TvAddonDetailContent(
                    row = netflixSignedInRow,
                    signingIn = true,
                    onToggleEnabled = {},
                    onToggleDefault = {},
                    onTest = {},
                    onRefresh = {},
                    onRemove = {},
                    onSignIn = { _, _, _ -> },
                    onSignOut = {},
                    onImportJs = {},
                    onSaveConfig = { _, _ -> },
                    initialPassword = "fixture-password",
                )
            }
        }
    }
}

@Composable
private fun rememberFixturePlayerState(playing: Boolean): WatchPlayerState {
    val position = remember { mutableLongStateOf(600_000L) }
    val buffered = remember { mutableLongStateOf(1_200_000L) }
    val duration = remember { mutableLongStateOf(3_600_000L) }
    val isPlaying = remember(playing) { mutableStateOf(playing) }
    val isBuffering = remember { mutableStateOf(false) }
    val isDragging = remember { mutableStateOf(false) }
    val cues = remember { mutableStateOf(emptyList<androidx.media3.common.text.Cue>()) }
    val heights = remember { mutableStateOf(listOf(1080, 720)) }
    val error = remember { mutableStateOf<String?>(null) }
    return remember(playing) {
        WatchPlayerState(
            player = null,
            positionState = position,
            bufferedState = buffered,
            durationState = duration,
            playingState = isPlaying,
            bufferingState = isBuffering,
            draggingState = isDragging,
            cuesState = cues,
            heightsState = heights,
            errorState = error,
        )
    }
}

@Composable
private fun SnackbarMessagesScreen(messages: List<String>) {
    AppScaffold(
        title = stringResource(R.string.stream_addons),
        onNavigateBack = {},
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            messages.forEach { msg ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}
