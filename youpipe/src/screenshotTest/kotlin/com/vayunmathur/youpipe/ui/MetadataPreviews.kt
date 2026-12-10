package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.IconSubscriptions
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.platform.tabRoute
import com.vayunmathur.youpipe.platform.SearchActions
import com.vayunmathur.youpipe.platform.SearchUiState
import com.vayunmathur.youpipe.platform.SubscriptionFeedActions
import com.vayunmathur.youpipe.platform.SubscriptionFeedUiState
import com.vayunmathur.youpipe.platform.VideoDetailActions
import com.vayunmathur.youpipe.platform.VideoDetailUiState
import com.vayunmathur.youpipe.platform.VideoRowState

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.data.Playlist
import com.vayunmathur.youpipe.data.Subscription
import com.vayunmathur.youpipe.domain.RecommendationPreset
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import com.vayunmathur.youpipe.ui.dialogs.AddToPlaylistDialogContent
import com.vayunmathur.youpipe.ui.dialogs.AddToWatchLaterDialogContent
import com.vayunmathur.youpipe.ui.dialogs.ClearHistoryDialogContent
import com.vayunmathur.youpipe.ui.dialogs.CreatePlaylistDialogContent
import com.vayunmathur.youpipe.ui.dialogs.CreateSubscriptionCategoryDialogContent
import com.vayunmathur.youpipe.ui.dialogs.DownloadOptionsDialogContent

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Desktop-shaped: exercises the Expanded two-pane and adaptive feed grids. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/**
 * Store listing images for `:youpipe`, rendered from Compose previews instead of from an
 * instrumented test on a device. See `common-conventions-preview-metadata`.
 *
 * Things to keep in mind when editing:
 *
 *  - Order comes from the function names. The generated PNG filenames embed them, so
 *    `Preview1Home`/`Preview2Video`/... sort into listing order. Renumber when reordering.
 *  - Everything is a literal, including the "1.2M views | 3 days ago" lines. The app formats
 *    those against the current clock; hard-coding them is what keeps a re-render from
 *    producing a different image tomorrow.
 *  - Thumbnails and avatars are left blank on purpose. Layoutlib has no network, so
 *    [VideoRow] draws its placeholder block instead — which is also what the app shows for
 *    the first few hundred milliseconds of a cold feed.
 *  - The player is a plain black block. Layoutlib cannot render an ExoPlayer surface, so
 *    [VideoDetailScreen] takes it as a slot and these previews stand something in.
 *  - Each preview needs @PreviewTest as well as @Preview, and they must be members of a
 *    class. @Preview alone, or a top-level function, renders in Studio but is not collected
 *    as a screenshot test — which surfaces as "did not discover any tests".
 */
class MetadataPreviews {

    @PreviewTest
    @Preview(name = "1-home", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Home() {
        ChromePreview(selectedTab = 0)
    }

    @PreviewTest
    @Preview(name = "2-video", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Video() {
        DynamicTheme(darkTheme = true) {
            VideoDetailScreen(
                state = SampleVideo,
                actions = VideoDetailActions.Noop,
                player = { PlayerPlaceholder() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-related", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Related() {
        DynamicTheme(darkTheme = true) {
            VideoDetailScreen(
                state = SampleVideo,
                actions = VideoDetailActions.Noop,
                initialTab = 1,
                player = { PlayerPlaceholder() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-subscriptions", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Subscriptions() {
        DynamicTheme(darkTheme = true) {
            SubscriptionFeedContent()
        }
    }

    /** The Subscriptions tab body (Preview4), factored out so [ChromePreview] can reuse it. */
    @Composable
    private fun SubscriptionFeedContent() {
        SubscriptionVideosScreen(
            state = SubscriptionFeedUiState(
                    videos = listOf(
                        VideoRowState(
                            videoID = 11,
                            title = "Rewiring a 1970s Synthesizer, Part 4",
                            author = "Look Mum No Computer",
                            stats = "94K views | 6 hours ago",
                        ),
                        VideoRowState(
                            videoID = 12,
                            title = "The Fastest Way to Sort a Million Integers",
                            author = "Creel",
                            stats = "137K views | 1 day ago",
                            percentWatched = 0.63f,
                        ),
                        VideoRowState(
                            videoID = 13,
                            title = "Restoring a Water-Damaged ThinkPad",
                            author = "Rossmann Repair",
                            stats = "421K views | 2 days ago",
                        ),
                        VideoRowState(
                            videoID = 14,
                            title = "A Field Guide to the Birds of the Cairngorms",
                            author = "Slow Nature",
                            stats = "38K views | 3 days ago",
                        ),
                        VideoRowState(
                            videoID = 15,
                            title = "Building a CPU From Scratch: The Fetch Unit",
                            author = "Ben Eater",
                            stats = "1.1M views | 4 days ago",
                            percentWatched = 0.08f,
                        ),
                    ),
                ),
                actions = SubscriptionFeedActions.Noop,
            )
    }

    @PreviewTest
    @Preview(name = "5-expanded-home", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview5ExpandedHome() {
        ChromePreview(selectedTab = 0)
    }

    @PreviewTest
    @Preview(name = "6-expanded-video", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview6ExpandedVideo() {
        DynamicTheme(darkTheme = true) {
            VideoDetailScreen(
                state = SampleVideo,
                actions = VideoDetailActions.Noop,
                player = { PlayerPlaceholder() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-expanded-subscriptions", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    // CHROME EXEMPT: pushed subscription-videos route renders with no tab chrome on device.
    fun Preview7ExpandedSubscriptions() {
        DynamicTheme(darkTheme = true) {
            SubscriptionVideosScreen(
                state = SubscriptionFeedUiState(
                    videos = listOf(
                        VideoRowState(
                            videoID = 11,
                            title = "Rewiring a 1970s Synthesizer, Part 4",
                            author = "Look Mum No Computer",
                            stats = "94K views | 6 hours ago",
                        ),
                        VideoRowState(
                            videoID = 12,
                            title = "The Fastest Way to Sort a Million Integers",
                            author = "Creel",
                            stats = "137K views | 1 day ago",
                            percentWatched = 0.63f,
                        ),
                        VideoRowState(
                            videoID = 13,
                            title = "Restoring a Water-Damaged ThinkPad",
                            author = "Rossmann Repair",
                            stats = "421K views | 2 days ago",
                        ),
                        VideoRowState(
                            videoID = 14,
                            title = "A Field Guide to the Birds of the Cairngorms",
                            author = "Slow Nature",
                            stats = "38K views | 3 days ago",
                        ),
                    ),
                ),
                actions = SubscriptionFeedActions.Noop,
            )
        }
    }

    /** The Home tab body, factored out so [ChromePreview] can host it behind the real tabs. */
    @Composable
    private fun HomeContent() {
        SearchScreen(
            state = SearchUiState(
                recommendations = listOf(
                    VideoRowState(
                        videoID = 1,
                        title = "The Absurd Engineering Inside a Modern Camera Sensor",
                        author = "Veritasium",
                        stats = "4.1M views | 2 weeks ago",
                        reason = "you watch a lot of optics",
                        percentWatched = 0.42f,
                    ),
                    VideoRowState(
                        videoID = 2,
                        title = "I Rebuilt My Home Server Rack (Again)",
                        author = "Linus Tech Tips",
                        stats = "1.2M views | 3 days ago",
                        reason = "from a channel you follow",
                    ),
                    VideoRowState(
                        videoID = 3,
                        title = "Why Bridges Don't Fall Down",
                        author = "Practical Engineering",
                        stats = "873K views | 1 month ago",
                        reason = "similar to Structural Failures Explained",
                        percentWatched = 1f,
                    ),
                    VideoRowState(
                        videoID = 4,
                        title = "Making Sourdough With No Starter",
                        author = "Adam Ragusea",
                        stats = "612K views | 5 days ago",
                        reason = "new upload",
                    ),
                    VideoRowState(
                        videoID = 5,
                        title = "Every Rust Borrow Checker Error, Explained",
                        author = "No Boilerplate",
                        stats = "298K views | 2 months ago",
                        reason = "you watch a lot of Rust",
                        percentWatched = 0.15f,
                    ),
                ),
            ),
            actions = SearchActions.Noop,
        )
    }


    // ---- Route coverage captures (RouteScreenshotCoverage) ----------------
    // The pages below are ViewModel binders, so each capture renders the
    // route's own content slice — the same rows, sections and dialog contents
    // the binder composes — from the literal fixtures above. Dialog routes
    // render their stateless dialog content directly.

    @PreviewTest
    @Preview(name = "8-history", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8History() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                FeedGrid(
                    rows = SampleRows,
                    key = { it.videoID },
                    modifier = Modifier.fillMaxSize().padding(padding),
                ) { row -> VideoRow(row = row) }
            }
        }
    }

    @PreviewTest
    @Preview(name = "9-saved", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9Saved() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "Saved") { padding ->
                LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                    item {
                        ListItem(
                            leadingContent = { IconDownload() },
                            supportingContent = { Text("3 videos") },
                        ) { Text(stringResource(R.string.title_downloads)) }
                    }
                    item {
                        ListItem(
                            leadingContent = { IconList() },
                            supportingContent = { Text("12 videos") },
                        ) { Text(stringResource(R.string.playlist_watch_later)) }
                    }
                    items(SamplePlaylists, key = { it.id }) { playlist ->
                        ListItem(
                            leadingContent = { IconList() },
                            supportingContent = { Text("4 videos") },
                        ) { Text(playlist.name) }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "10-settings", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10Settings() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "Settings") { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    SettingsRow(title = stringResource(R.string.settings_general_content), onClick = {})
                    SettingsRow(
                        title = stringResource(R.string.settings_sponsorblock),
                        supportingText = "5 of 8 categories blocked",
                        onClick = {},
                    )
                    SettingsRow(
                        title = stringResource(R.string.label_recommendations),
                        supportingText = "Balanced",
                        onClick = {},
                    )
                    SettingsRow(title = stringResource(R.string.settings_data), onClick = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "11-video-page", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11VideoPage() {
        DynamicTheme(darkTheme = true) {
            VideoDetailScreen(
                state = SampleVideo,
                actions = VideoDetailActions.Noop,
                player = { PlayerPlaceholder() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "12-channel-page", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12ChannelPage() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    ChannelHeader(
                        ChannelInfo(
                            name = "Look Mum No Computer",
                            channelID = "UCsample",
                            subscribers = 812_000,
                            videos = 214,
                            avatar = "",
                        ),
                    )
                    FeedGrid(
                        rows = SampleRows,
                        key = { it.videoID },
                        modifier = Modifier.weight(1f),
                    ) { row -> VideoRow(row = row) }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "13-subscription-videos-page", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview13SubscriptionVideosPage() {
        DynamicTheme(darkTheme = true) {
            SubscriptionVideosScreen(
                state = SubscriptionFeedUiState(videos = SampleRows),
                actions = SubscriptionFeedActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "14-create-subscription-category", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview14CreateSubscriptionCategory() {
        DynamicTheme(darkTheme = true) {
            CreateSubscriptionCategoryDialogContent(
                editingId = null,
                subscriptions = SampleSubscriptions,
                categoryNames = listOf("News", "Music"),
                initialSelectedIds = setOf(1L),
                onSubmit = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "15-downloads", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview15Downloads() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.title_downloads)) { padding ->
                FeedGrid(
                    rows = SampleRows,
                    key = { it.videoID },
                    modifier = Modifier.fillMaxSize().padding(padding),
                ) { row -> VideoRow(row = row) }
            }
        }
    }

    @PreviewTest
    @Preview(name = "16-playlist-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview16PlaylistDetail() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "Weekend Projects") { padding ->
                FeedGrid(
                    rows = SampleRows,
                    key = { it.videoID },
                    modifier = Modifier.fillMaxSize().padding(padding),
                ) { row -> VideoRow(row = row) }
            }
        }
    }

    @PreviewTest
    @Preview(name = "17-create-playlist", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview17CreatePlaylist() {
        DynamicTheme(darkTheme = true) {
            CreatePlaylistDialogContent(
                existingNames = SamplePlaylists.map { it.name },
                onCreate = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "18-add-to-playlist", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview18AddToPlaylist() {
        DynamicTheme(darkTheme = true) {
            AddToPlaylistDialogContent(
                playlists = SamplePlaylists,
                existingNames = SamplePlaylists.map { it.name },
                membership = setOf(1L),
                onCreate = {},
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "19-add-to-watch-later", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview19AddToWatchLater() {
        DynamicTheme(darkTheme = true) {
            AddToWatchLaterDialogContent(onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "20-settings-general", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview20SettingsGeneral() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.settings_general_content)) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
                ) {
                    SettingsSection(title = stringResource(R.string.label_general)) {
                        SettingsRow(
                            title = stringResource(R.string.label_default_page),
                            supportingText = stringResource(com.vayunmathur.library.ui.R.string.home),
                            onClick = {},
                        )
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_clickbait),
                            supportingText = stringResource(R.string.label_clickbait_description),
                            checked = true,
                            onCheckedChange = {},
                        )
                    }
                    SettingsSection(title = stringResource(R.string.label_player)) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_keep_controls_visible),
                            supportingText = stringResource(R.string.label_keep_controls_visible_description),
                            checked = false,
                            onCheckedChange = {},
                        )
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_notification_style_progress),
                            supportingText = stringResource(R.string.label_notification_style_progress_description),
                            checked = true,
                            onCheckedChange = {},
                        )
                    }
                    SettingsSection(title = stringResource(R.string.label_youtube_content)) {
                        SettingsRow(
                            title = stringResource(R.string.label_youtube_language),
                            supportingText = stringResource(R.string.label_system_default),
                            onClick = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "21-settings-sponsor-block", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview21SettingsSponsorBlock() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.settings_sponsorblock)) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
                ) {
                    SettingsSection(title = stringResource(R.string.label_sponsorblock)) {
                        YouPipeViewModel.ALL_SPONSOR_CATEGORIES.forEach { category ->
                            SettingsSwitchRow(
                                title = YouPipeViewModel.SPONSOR_CATEGORY_LABELS[category] ?: category,
                                checked = category in SampleSponsorCategories,
                                onCheckedChange = {},
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "22-settings-recommendations", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview22SettingsRecommendations() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.label_recommendations)) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
                ) {
                    androidx.compose.foundation.layout.Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        RecommendationPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = preset == RecommendationPreset.BALANCED,
                                onClick = {},
                                label = { Text(presetLabel(preset)) },
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                    }
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text(stringResource(R.string.label_dial_discovery))
                        Slider(value = 0.5f, onValueChange = {}, valueRange = 0f..1f)
                        Text(stringResource(R.string.label_dial_fresh))
                        Slider(value = 0.35f, onValueChange = {}, valueRange = 0f..1f)
                        Text(stringResource(R.string.label_dial_diverse))
                        Slider(value = 0.65f, onValueChange = {}, valueRange = 0f..1f)
                    }
                    SettingsSection(title = stringResource(R.string.label_rec_sources)) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_source_related),
                            checked = true,
                            onCheckedChange = {},
                        )
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_source_trending),
                            checked = true,
                            onCheckedChange = {},
                        )
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_source_subscription),
                            checked = false,
                            onCheckedChange = {},
                        )
                    }
                    SettingsSection(title = stringResource(R.string.label_rec_content_filters)) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_hide_shorts),
                            checked = false,
                            onCheckedChange = {},
                        )
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_hide_live),
                            checked = true,
                            onCheckedChange = {},
                        )
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_hide_paid),
                            checked = true,
                            onCheckedChange = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "23-settings-data", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview23SettingsData() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.settings_data)) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
                ) {
                    SettingsSection(title = stringResource(R.string.title_history)) {
                        SettingsRow(title = stringResource(R.string.clear_history), onClick = {})
                    }
                    SettingsSection(title = stringResource(R.string.label_backup_restore)) {
                        SettingsRow(title = stringResource(R.string.label_export_youpipe), onClick = {})
                        SettingsRow(title = stringResource(R.string.label_restore_youpipe), onClick = {})
                        SettingsRow(title = stringResource(R.string.label_import_newpipe), onClick = {})
                        SettingsRow(title = stringResource(R.string.label_import_youtube), onClick = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "24-manage-interests", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview24ManageInterests() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.title_manage_interests)) { padding ->
                LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                    item {
                        Text(
                            stringResource(R.string.label_your_channels),
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    items(SampleSubscriptions, key = { "ch-${it.id}" }) { subscription ->
                        ListItem(
                            supportingContent = { Text(subscription.channelID) },
                            trailingContent = {
                                TextButton(onClick = {}) { Text(stringResource(R.string.action_unpin)) }
                            },
                        ) { Text(subscription.name) }
                    }
                    item {
                        Text(
                            stringResource(R.string.label_your_topics),
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    items(listOf("camera sensors", "rust", "sourdough"), key = { "kw-$it" }) { keyword ->
                        ListItem(
                            trailingContent = {
                                TextButton(onClick = {}) {
                                    Text(stringResource(com.vayunmathur.library.ui.R.string.remove))
                                }
                            },
                        ) { Text(keyword) }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "25-clear-history-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview25ClearHistoryDialog() {
        DynamicTheme(darkTheme = true) {
            ClearHistoryDialogContent(onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "26-download-options-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview26DownloadOptionsDialog() {
        DynamicTheme(darkTheme = true) {
            DownloadOptionsDialogContent(
                videoStreams = SampleVideoStreams,
                audioStreams = SampleAudioStreams,
                onDismiss = {},
                onDownload = { _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "27-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview27Loading() {
        DynamicTheme(darkTheme = true) {
            val tabs = listOf<RouteTab<Route>>(
                RouteTab(Route.Home, "Home", { IconHome() }),
                RouteTab(Route.Subscriptions, "Subscriptions", { IconSubscriptions() }),
                RouteTab(Route.History, "History", { IconHistory() }),
                RouteTab(Route.Saved, "Saved", { IconSave() }),
                RouteTab(Route.Settings, "Settings", { IconSettings() }),
            )
            val backStack = NavBackStack<Route>(arrayOf(Route.Loading))
            TabbedPagerScaffold(
                backStack = backStack,
                tabs = tabs,
                loadingRoute = Route.Loading,
                loadingTabRoute = Route.Home,
            ) {
                YouPipeLoadingScreen()
            }
        }
    }

    /**
     * The app's real tab chrome around the home content: the same five
     * route tabs `Navigation` in MainActivity declares, in the same
     * route-backed [TabbedPagerScaffold]. History/Saved/Settings take
     * their ViewModels directly, so those entries show an empty page
     * (never visible — the shot stays on the selected tab).
     */
    @Composable
    private fun ChromePreview(selectedTab: Int) {
        DynamicTheme(darkTheme = true) {
            val tabs = listOf<RouteTab<Route>>(
                RouteTab(Route.Home, "Home", { IconHome() }),
                RouteTab(Route.Subscriptions, "Subscriptions", { IconSubscriptions() }),
                RouteTab(Route.History, "History", { IconHistory() }),
                RouteTab(Route.Saved, "Saved", { IconSave() }),
                RouteTab(Route.Settings, "Settings", { IconSettings() }),
            )
            val backStack = NavBackStack<Route>(arrayOf(tabRoute(selectedTab)))
            TabbedPagerScaffold(backStack = backStack, tabs = tabs) { route ->
                when (route) {
                    Route.Home -> HomeContent()
                    Route.Subscriptions -> SubscriptionFeedContent()
                    // ViewModel-coupled: empty placeholder, never visible.
                    else -> Box(Modifier.fillMaxSize())
                }
            }
        }
    }
}


private val SampleRows = listOf(
    VideoRowState(
        videoID = 31,
        title = "Rewiring a 1970s Synthesizer, Part 4",
        author = "Look Mum No Computer",
        stats = "94K views | 6 hours ago",
        percentWatched = 0.63f,
    ),
    VideoRowState(
        videoID = 32,
        title = "The Fastest Way to Sort a Million Integers",
        author = "Creel",
        stats = "137K views | 1 day ago",
    ),
    VideoRowState(
        videoID = 33,
        title = "Restoring a Water-Damaged ThinkPad",
        author = "Rossmann Repair",
        stats = "421K views | 2 days ago",
        percentWatched = 0.08f,
    ),
    VideoRowState(
        videoID = 34,
        title = "A Field Guide to the Birds of the Cairngorms",
        author = "Slow Nature",
        stats = "38K views | 3 days ago",
    ),
)

private val SamplePlaylists = listOf(
    Playlist(id = 1, name = "Watch later", mandatory = true),
    Playlist(id = 2, name = "Music Mix"),
    Playlist(id = 3, name = "Weekend Projects"),
)

private val SampleSubscriptions = listOf(
    Subscription(id = 1, name = "Look Mum No Computer", channelID = "UCsample1", avatarURL = ""),
    Subscription(id = 2, name = "Creel", channelID = "UCsample2", avatarURL = ""),
    Subscription(id = 3, name = "Slow Nature", channelID = "UCsample3", avatarURL = ""),
)

private val SampleSponsorCategories = setOf("sponsor", "selfpromo", "intro", "outro", "interaction")

private val SampleVideoStreams = listOf(
    VideoStream("https://v/360", 640, 360, 800_000, 30, "360p", "vp09", 5_000),
    VideoStream("https://v/720", 1280, 720, 2_000_000, 30, "720p", "av01", 9_000),
)

private val SampleAudioStreams = listOf(
    AudioStream("https://a/en", 128_000, "en", "opus", 2_000, displayName = "English"),
    AudioStream("https://a/es", 96_000, "es", "opus", 1_500, displayName = "Spanish"),
)

/** Stands in for the player surface, which Layoutlib cannot render. */
@Composable
private fun PlayerPlaceholder() {
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black))
}

private val SampleVideo = VideoDetailUiState(
    loaded = true,
    title = "The Absurd Engineering Inside a Modern Camera Sensor",
    byline = "Veritasium | 4.1M views | 2 weeks ago",
    description = "Every photo you take passes through a grid of a few million light wells, " +
        "each one only a couple of microns across. This video takes one apart.",
    comments = listOf(
        Comment(
            text = "The part about microlenses at 8:12 finally made this click for me. Thank you.",
            author = "@marta_builds",
            likes = 2841,
            dislikes = 0,
        ),
        Comment(
            text = "I work in sensor fab and this is the first video I've seen get the well " +
                "capacity explanation right.",
            author = "@quietfab",
            likes = 1930,
            dislikes = 0,
        ),
        Comment(
            text = "Watched this three times. Sending it to my photography class.",
            author = "@ansel_at_home",
            likes = 604,
            dislikes = 0,
        ),
        Comment(
            text = "Would love a follow-up on global vs rolling shutter.",
            author = "@ph_otto",
            likes = 288,
            dislikes = 0,
        ),
    ),
    relatedVideos = listOf(
        VideoRowState(
            videoID = 21,
            title = "How Rolling Shutter Bends Reality",
            author = "Smarter Every Day",
            stats = "9.8M views | 3 years ago",
        ),
        VideoRowState(
            videoID = 22,
            title = "Why Film Still Looks Better (Sometimes)",
            author = "Corridor Crew",
            stats = "2.4M views | 8 months ago",
        ),
        VideoRowState(
            videoID = 23,
            title = "Inside a Photolithography Machine",
            author = "Asianometry",
            stats = "1.7M views | 1 year ago",
            percentWatched = 0.31f,
        ),
        VideoRowState(
            videoID = 24,
            title = "The Colour Science of Bayer Filters",
            author = "Technology Connections",
            stats = "986K views | 2 years ago",
        ),
    ),
)
