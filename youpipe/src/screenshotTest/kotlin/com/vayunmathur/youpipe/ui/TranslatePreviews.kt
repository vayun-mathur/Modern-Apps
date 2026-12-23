package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.tv.MaTvTheme
import com.vayunmathur.library.tv.TvAccent
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvDimens
import com.vayunmathur.library.tv.TvEmptyState
import com.vayunmathur.library.tv.TvGrid
import com.vayunmathur.library.tv.TvInfoCard
import com.vayunmathur.library.tv.TvListRow
import com.vayunmathur.library.tv.TvScreenHeader
import com.vayunmathur.library.tv.tvFullWidth
import com.vayunmathur.library.tv.tvGridHeader
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconRemove
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.data.Subscription
import com.vayunmathur.youpipe.domain.AiSegment
import com.vayunmathur.youpipe.domain.RecommendationPreset
import com.vayunmathur.youpipe.platform.SearchActions
import com.vayunmathur.youpipe.platform.SearchUiState
import com.vayunmathur.youpipe.platform.VideoDetailActions
import com.vayunmathur.youpipe.platform.VideoDetailUiState
import com.vayunmathur.youpipe.platform.VideoRowState
import com.vayunmathur.youpipe.ui.tv.TV_GRID_COLUMNS
import com.vayunmathur.youpipe.ui.tv.TvCaptionSheet
import com.vayunmathur.youpipe.ui.tv.TvVideoCard
import com.vayunmathur.youpipe.ui.tv.TvVideoRow
import kotlin.time.Instant

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val TV = "spec:width=960dp,height=540dp,dpi=320"

private val FIXED_UPLOAD_INSTANT = Instant.fromEpochSeconds(1_700_000_000L)

private val TranslateSubscriptions = listOf(
    Subscription(id = 1, name = "Look Mum No Computer", channelID = "UCsample1", avatarURL = ""),
    Subscription(id = 2, name = "Creel", channelID = "UCsample2", avatarURL = ""),
)

private val TranslateVideoStreams = listOf(
    VideoStream("https://v/1080", 1920, 1080, 4_000_000, 60, "1080p", "avc1", 25_000_000),
    VideoStream("https://v/720", 1280, 720, 2_000_000, 30, "720p", "av01", 12_000_000),
)

private val TranslateSubtitles = listOf(
    SubtitleTrack("https://s/en", "en", "English", autoGenerated = false, mimeType = "text/vtt"),
    SubtitleTrack("https://s/es", "es", "Spanish", autoGenerated = true, mimeType = "text/vtt"),
)

private val TranslateChapters = listOf(
    VideoChapter(time = 0, title = "Introduction", previewURL = null),
    VideoChapter(time = 120_000, title = "Inside the Sensor Die", previewURL = null),
    VideoChapter(time = 360_000, title = "Noise Floor Measurements", previewURL = null),
)

private val TranslateTvRows = listOf(
    TvVideoRow(
        row = VideoRowState(
            videoID = 101,
            title = "The Absurd Engineering Inside a Modern Camera Sensor",
            author = "Veritasium",
            stats = "4.1M views | 2 weeks ago",
            percentWatched = 0.45f,
        ),
        info = VideoInfo(
            name = "The Absurd Engineering Inside a Modern Camera Sensor",
            videoID = 101,
            duration = 1245,
            views = 4_100_000,
            uploadDate = FIXED_UPLOAD_INSTANT,
            thumbnailURL = "",
            author = "Veritasium",
        ),
    ),
    TvVideoRow(
        row = VideoRowState(
            videoID = 102,
            title = "Building a CPU From Scratch: The Fetch Unit",
            author = "Ben Eater",
            stats = "1.1M views | 4 days ago",
        ),
        info = VideoInfo(
            name = "Building a CPU From Scratch: The Fetch Unit",
            videoID = 102,
            duration = 1680,
            views = 1_100_000,
            uploadDate = FIXED_UPLOAD_INSTANT,
            thumbnailURL = "",
            author = "Ben Eater",
        ),
    ),
)

/**
 * Translator-only previews (`group = "translate"`) covering non-store UI states,
 * dialogs, player controls, settings sections, snackbars, and TV screens so every
 * translatable string in `res/values/strings.xml` receives a red-box entry in
 * `metadata_data/photos/youpipe/strings.json`.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-empty-feed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptyFeed() {
        DynamicTheme(darkTheme = true) {
            SearchScreen(
                state = SearchUiState(recommendations = emptyList(), recommendationsLoading = false),
                actions = SearchActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-loading-feed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91LoadingFeed() {
        DynamicTheme(darkTheme = true) {
            SearchScreen(
                state = SearchUiState(recommendations = emptyList(), recommendationsLoading = true),
                actions = SearchActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-video-feed-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92VideoFeedStates() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.label_recommendations)) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    VideoRow(
                        row = VideoRowState(
                            videoID = 1,
                            title = "Feature Documentary: Deep Sea Hydrothermal Vents",
                            author = "Ocean Film Archive",
                            stats = stringResource(R.string.video_stat_paid_format, "3 days ago"),
                        ),
                    )
                    VideoRow(
                        row = VideoRowState(
                            videoID = 2,
                            title = "YOU WON'T BELIEVE WHAT HAPPENED TO THIS GPU!",
                            author = "Tech Clips",
                            stats = "215K views | 1 day ago",
                            clickbaitLikely = true,
                        ),
                    )
                    Card(Modifier.fillMaxWidth().padding(16.dp)) {
                        Column(Modifier.padding(vertical = 8.dp)) {
                            ListItem { Text(stringResource(R.string.action_not_interested)) }
                            ListItem { Text(stringResource(R.string.action_more_like_this)) }
                            ListItem { Text(stringResource(R.string.action_pin_channel)) }
                            ListItem { Text(stringResource(R.string.action_block_channel)) }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-video-time-ago", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93VideoTimeAgo() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.title_history)) { padding ->
                LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                    item {
                        ListItem(supportingContent = { Text(stringResource(R.string.time_ago_just_now)) }) {
                            Text("Live Workshop Stream Recap")
                        }
                    }
                    item {
                        ListItem(
                            supportingContent = {
                                Text(pluralStringResource(R.plurals.time_ago_minutes, 5, 5))
                            },
                        ) {
                            Text("Quick Oscilloscope Probe Calibration")
                        }
                    }
                    item {
                        ListItem(
                            supportingContent = {
                                Text(pluralStringResource(R.plurals.time_ago_hours, 3, 3))
                            },
                        ) {
                            Text("Rewiring a 1970s Synthesizer, Part 4")
                        }
                    }
                    item {
                        ListItem(
                            supportingContent = {
                                Text(pluralStringResource(R.plurals.time_ago_days, 2, 2))
                            },
                        ) {
                            Text("Restoring a Water-Damaged ThinkPad")
                        }
                    }
                    item {
                        ListItem(
                            supportingContent = {
                                Text(pluralStringResource(R.plurals.time_ago_months, 6, 6))
                            },
                        ) {
                            Text("Why Bridges Don't Fall Down")
                        }
                    }
                    item {
                        ListItem(
                            supportingContent = {
                                Text(pluralStringResource(R.plurals.time_ago_years, 2, 2))
                            },
                        ) {
                            Text("The Colour Science of Bayer Filters")
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-video-details-ai-cast", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94VideoDetailsAiCast() {
        DynamicTheme(darkTheme = true) {
            val paidByline = stringResource(R.string.video_info_paid_format, "Veritasium", "2 days ago")
            VideoDetailScreen(
                state = VideoDetailUiState(
                    loaded = true,
                    title = "How Modern Camera Sensors Capture Light",
                    byline = paidByline,
                    description = "A breakdown of photodiode wells and microlens arrays.",
                    originalTitle = "YOU WON'T BELIEVE THIS CAMERA SENSOR!",
                    showingOriginalTitle = false,
                    noTranscriptNote = true,
                ),
                actions = VideoDetailActions.Noop,
                player = {
                    CastingPanel(
                        receiverName = "Living Room TV",
                        onStop = {},
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    )
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-video-honest-and-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95VideoHonestAndError() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                VideoDetailScreen(
                    state = VideoDetailUiState(
                        loaded = true,
                        title = "YOU WON'T BELIEVE THIS CAMERA SENSOR!",
                        byline = "Veritasium | 4.1M views | 2 weeks ago",
                        originalTitle = "YOU WON'T BELIEVE THIS CAMERA SENSOR!",
                        showingOriginalTitle = true,
                    ),
                    actions = VideoDetailActions.Noop,
                    player = {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black))
                    },
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Card {
                        Column(Modifier.padding(16.dp)) {
                            Text(stringResource(R.string.video_load_error))
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = {}) {
                                Text(stringResource(R.string.action_go_back))
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-player-controls", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96PlayerControls() {
        DynamicTheme(darkTheme = true) {
            val unlockDesc = stringResource(R.string.cd_unlock_controls)
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                VideoPlayerTopControls(
                    hasAudio = true,
                    languages = listOf("en", "es"),
                    languageEntries = listOf("en" to "English", "es" to "Spanish"),
                    language = "en",
                    onLanguageChange = {},
                    isVideoMenuExpanded = false,
                    onVideoMenuExpandedChange = {},
                    isLanguageMenuExpanded = false,
                    onLanguageMenuExpandedChange = {},
                    isCaptionMenuExpanded = false,
                    onCaptionMenuExpandedChange = {},
                    isSpeedMenuExpanded = false,
                    onSpeedMenuExpandedChange = {},
                    currentVideoStream = TranslateVideoStreams.first(),
                    onVideoStreamChange = {},
                    videoStreams = TranslateVideoStreams,
                    subtitles = TranslateSubtitles,
                    selectedSubtitle = null,
                    onSubtitleChange = {},
                    segments = TranslateChapters,
                    onChapterMenuVisibleChange = {},
                    playbackSpeed = 1.5f,
                    onSpeedChange = {},
                    isCasting = false,
                    onCastClick = {},
                )

                // Quality, caption and tempo/pitch menus rendered inline so PreviewStringCapture
                // captures them without a Popup window.
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.video_quality_fps_codec, "1080p", 60, "avc"),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        HorizontalDivider()
                        Text(stringResource(R.string.off), style = MaterialTheme.typography.bodyMedium)
                        HorizontalDivider()
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.playback_tempo),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                stringResource(R.string.playback_tempo_value, formatTempo(1.5f)),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        val decSpeedDesc = stringResource(R.string.cd_decrease_speed)
                        val incSpeedDesc = stringResource(R.string.cd_increase_speed)
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = {},
                                modifier = Modifier.semantics { contentDescription = decSpeedDesc },
                            ) { IconRemove(modifier = Modifier.clearAndSetSemantics {}) }
                            Slider(
                                value = 1.5f,
                                onValueChange = {},
                                valueRange = 0.25f..2f,
                                steps = 34,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {},
                                modifier = Modifier.semantics { contentDescription = incSpeedDesc },
                            ) { IconAdd(modifier = Modifier.clearAndSetSemantics {}) }
                        }
                        HorizontalDivider()
                        YouPipeNowPlayingBar(
                            title = "Alpine ridge traverse",
                            author = "Mountain Trails",
                            thumbnailUrl = "",
                            isPlaying = true,
                            onOpen = {},
                            onTogglePlayPause = {},
                            onClose = {},
                        )
                        YouPipeNowPlayingBar(
                            title = "Alpine ridge traverse",
                            author = "Mountain Trails",
                            thumbnailUrl = "",
                            isPlaying = false,
                            onOpen = {},
                            onTogglePlayPause = {},
                            onClose = {},
                        )
                        HorizontalDivider()
                        TextButton(onClick = {}, modifier = Modifier.align(Alignment.End)) {
                            Text(stringResource(R.string.reset))
                        }
                    }
                }

                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    IconButton(
                        onClick = {},
                        modifier = Modifier
                            .background(Color.White.copy(alpha = 0.15f), CircleShape)
                            .size(56.dp)
                            .semantics { contentDescription = unlockDesc },
                    ) {
                        IconLock(
                            tint = Color.White,
                            modifier = Modifier.size(28.dp).clearAndSetSemantics {},
                        )
                    }
                }

                VideoPlayerSeekRow(
                    currentPosition = 185_000L,
                    bufferedPosition = 320_000L,
                    duration = 600_000L,
                    isPlaying = true,
                    useNotificationStyle = false,
                    sponsorSegments = listOf(AiSegment("sponsor", 60_000L, 110_000L, 0.9f)),
                    onSeekChange = {},
                    onSeekFinished = {},
                    onSeekTo = {},
                    isFullscreen = true,
                    onLock = {},
                    onFullscreenChange = {},
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-player-chapters", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97PlayerChapters() {
        DynamicTheme(darkTheme = true) {
            VideoPlayerChapterSheet(
                segments = TranslateChapters,
                currentPosition = 150_000L,
                onSeekTo = {},
                onDismiss = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-subscriptions-channel", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98SubscriptionsChannel() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.title_subscriptions)) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                    ListItem(
                        content = { Text(stringResource(R.string.loading_recent_subscriptions)) },
                        trailingContent = {
                            LinearProgressIndicator(progress = { 0.45f }, modifier = Modifier.width(64.dp))
                        },
                    )
                    ListItem(trailingContent = { IconButton(onClick = {}) { IconAdd() } }) {
                        Text(stringResource(R.string.label_groups))
                    }
                    ListItem { Text(stringResource(R.string.label_all_subscriptions)) }
                    ListItem { Text(stringResource(R.string.label_channels)) }
                    HorizontalDivider()
                    ChannelHeader(
                        ChannelInfo(
                            name = "Look Mum No Computer",
                            channelID = "UCsample1",
                            subscribers = 812_000,
                            videos = 214,
                            avatar = "",
                        ),
                    )
                    Button(onClick = {}, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Text(stringResource(R.string.action_subscribe))
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Text(stringResource(R.string.action_unsubscribe))
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-dialogs-category", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DialogsCategory() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Card {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                stringResource(R.string.title_create_subscription_category),
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = "Electronics",
                                onValueChange = {},
                                label = { Text(stringResource(R.string.label_category_name)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.label_select_subscriptions))
                            TranslateSubscriptions.forEach { sub ->
                                ListItem(
                                    trailingContent = {
                                        Checkbox(checked = sub.id == 1L, onCheckedChange = {})
                                    },
                                ) { Text(sub.name) }
                            }
                            Button(onClick = {}, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Text(stringResource(R.string.create))
                            }
                        }
                    }
                    Card {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                stringResource(R.string.title_update_subscription_category),
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.action_update))
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-dialogs-playlist-download", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aDialogsPlaylistDownload() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Card {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                stringResource(R.string.title_create_playlist),
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = "Weekend Projects",
                                onValueChange = {},
                                label = { Text(stringResource(R.string.label_playlist_name)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(onClick = {}, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Text(stringResource(R.string.create))
                            }
                        }
                    }
                    Card {
                        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.adding_to_watch_later))
                        }
                    }
                    Card {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                stringResource(R.string.download_options),
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.resolution),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(4.dp))
                            OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                                Text("720p - 12 MB", modifier = Modifier.weight(1f))
                                IconArrowDropDown()
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.language),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(4.dp))
                            OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                                Text("English", modifier = Modifier.weight(1f))
                                IconArrowDropDown()
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) }
                                TextButton(onClick = {}) { Text(stringResource(R.string.download)) }
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99b-playlist-empty-selection", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bPlaylistEmptySelection() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = { Text(stringResource(R.string.selected_count, "3")) },
                navigationIcon = { IconButton(onClick = {}) { IconClose() } },
                actions = { IconButton(onClick = {}) { IconDelete() } },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.playlist_empty))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99c-settings-sponsorblock", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cSettingsSponsorBlock() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.settings_sponsorblock)) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                    SettingsRow(
                        title = stringResource(R.string.settings_sponsorblock),
                        supportingText = pluralStringResource(R.plurals.settings_sponsorblock_summary, 3, 3, 8),
                        onClick = {},
                    )
                    SettingsRow(
                        title = stringResource(R.string.label_recommendations),
                        supportingText = stringResource(R.string.preset_custom),
                        onClick = {},
                    )
                    SettingsSection(title = stringResource(R.string.label_ai_sponsor)) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_ai_sponsor),
                            supportingText = stringResource(R.string.label_ai_sponsor_description),
                            checked = true,
                            onCheckedChange = {},
                        )
                        ListItem(
                            content = { Text("Sponsor") },
                            supportingContent = { Text(stringResource(R.string.ai_action_skip)) },
                            trailingContent = { IconArrowDropDown() },
                        )
                        ListItem(
                            content = { Text("Self-promotion") },
                            supportingContent = { Text(stringResource(R.string.ai_action_notify)) },
                            trailingContent = { IconArrowDropDown() },
                        )
                        ListItem(
                            content = { Text("Interaction Reminder") },
                            supportingContent = { Text(stringResource(R.string.ai_action_off)) },
                            trailingContent = { IconArrowDropDown() },
                        )
                    }
                    SettingsSection(title = stringResource(R.string.label_clickbait)) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_clickbait_hide),
                            supportingText = stringResource(R.string.label_clickbait_hide_description),
                            checked = false,
                            onCheckedChange = {},
                        )
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @PreviewTest
    @Preview(name = "99d-settings-recommendations-tail", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dSettingsRecommendationsTail() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.label_recommendations)) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        RecommendationPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = preset == RecommendationPreset.DEEP_DIVES,
                                onClick = {},
                                label = { Text(presetLabel(preset)) },
                            )
                        }
                    }
                    SettingsSection(title = stringResource(R.string.label_rec_sources)) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_source_top_channel),
                            checked = true,
                            onCheckedChange = {},
                        )
                        SettingsSwitchRow(
                            title = stringResource(R.string.label_source_search),
                            checked = true,
                            onCheckedChange = {},
                        )
                    }
                    SettingsSection(title = stringResource(R.string.label_rec_content_filters)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.label_min_duration),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            OutlinedTextField(
                                value = "60",
                                onValueChange = {},
                                singleLine = true,
                                modifier = Modifier.width(120.dp),
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.label_max_duration),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            OutlinedTextField(
                                value = "3600",
                                onValueChange = {},
                                singleLine = true,
                                modifier = Modifier.width(120.dp),
                            )
                        }
                    }
                    Button(
                        onClick = {},
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(stringResource(R.string.action_reset_algorithm))
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99e-manage-interests-full", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99eManageInterestsFull() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.title_manage_interests)) { padding ->
                LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                    item {
                        Text(
                            stringResource(R.string.label_your_channels),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    item {
                        ListItem(
                            content = { Text("Veritasium", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(stringResource(R.string.label_pinned)) },
                            trailingContent = {
                                Row {
                                    TextButton(onClick = {}) { Text(stringResource(R.string.action_unpin)) }
                                    TextButton(onClick = {}) { Text(stringResource(R.string.remove)) }
                                }
                            },
                        )
                    }
                    item {
                        ListItem(
                            content = { Text("Ben Eater", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingContent = {
                                Row {
                                    TextButton(onClick = {}) { Text(stringResource(R.string.action_pin)) }
                                    TextButton(onClick = {}) { Text(stringResource(R.string.remove)) }
                                }
                            },
                        )
                    }
                    item {
                        Text(
                            stringResource(R.string.label_blocked_channels),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    item {
                        ListItem(
                            content = { Text("Clickbait Daily") },
                            trailingContent = {
                                TextButton(onClick = {}) { Text(stringResource(R.string.action_unblock)) }
                            },
                        )
                    }
                    item {
                        Text(
                            stringResource(R.string.label_muted_keywords),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    item {
                        ListItem(
                            content = { Text("spoilers") },
                            trailingContent = {
                                TextButton(onClick = {}) { Text(stringResource(R.string.action_unmute)) }
                            },
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99f-manage-interests-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99fManageInterestsEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.title_manage_interests)) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    Text(
                        stringResource(R.string.label_your_channels),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                    Text(
                        stringResource(R.string.label_no_channels),
                        modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
                    )
                    Text(
                        stringResource(R.string.label_your_topics),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                    Text(
                        stringResource(R.string.label_no_topics),
                        modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
                    )
                    Text(
                        stringResource(R.string.label_blocked_channels),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                    Text(
                        stringResource(R.string.label_no_blocked_channels),
                        modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
                    )
                    Text(
                        stringResource(R.string.label_muted_keywords),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                    Text(
                        stringResource(R.string.label_no_muted_keywords),
                        modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99g-snackbars-playback-cast", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99gSnackbarsPlaybackCast() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(topBar = {}) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black))
                    Snackbar { Text(stringResource(R.string.playback_error)) }
                    Snackbar { Text(stringResource(R.string.ai_skipped_segment)) }
                    Snackbar { Text(stringResource(R.string.ai_segment_notice)) }
                    Snackbar { Text(stringResource(R.string.cast_install_prompt)) }
                    Snackbar { Text(stringResource(R.string.cast_update_prompt)) }
                    Snackbar { Text(stringResource(R.string.cast_failed)) }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99h-snackbars-data-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99hSnackbarsDataErrors() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.settings_data),
                snackbarHost = {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Snackbar { Text(stringResource(R.string.restore_unsupported_format)) }
                        Snackbar { Text(stringResource(R.string.no_app_found)) }
                    }
                },
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    SettingsSection(title = stringResource(R.string.label_backup_restore)) {
                        SettingsRow(title = stringResource(R.string.label_restore_youpipe), onClick = {})
                        SettingsRow(title = stringResource(R.string.label_import_newpipe), onClick = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99i-tv-home-shelves", device = TV, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99iTvHomeShelves() {
        TvTranslateFrame {
            val continueTitle = stringResource(R.string.tv_shelf_continue)
            val forYouTitle = stringResource(R.string.tv_shelf_for_you)
            TvGrid(columns = TV_GRID_COLUMNS, modifier = Modifier.fillMaxSize()) {
                tvGridHeader(key = "continue-header", title = continueTitle, first = true)
                items(TranslateTvRows.size, key = { "c-${TranslateTvRows[it].row.videoID}" }) { index ->
                    TvVideoCard(item = TranslateTvRows[index], onOpen = {})
                }
                tvGridHeader(key = "for-you-header", title = forYouTitle, first = false)
                items(TranslateTvRows.size, key = { "f-${TranslateTvRows[it].row.videoID}" }) { index ->
                    TvVideoCard(item = TranslateTvRows[index], onOpen = {})
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @PreviewTest
    @Preview(name = "99j-tv-video-detail", device = TV, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99jTvVideoDetail() {
        TvTranslateFrame {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = TvDimens.SafeHorizontal, vertical = TvDimens.SafeVertical),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TvScreenHeader(
                    title = "The Absurd Engineering Inside a Modern Camera Sensor",
                    actions = {
                        TvButton(text = stringResource(R.string.action_close), onClick = {})
                    },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TvButton(
                        text = stringResource(R.string.tv_action_resume),
                        onClick = {},
                        icon = { IconPlay() },
                        primary = true,
                    )
                    TvButton(text = stringResource(R.string.play), onClick = {}, icon = { IconPlay() })
                    TvButton(text = stringResource(R.string.tv_action_details), onClick = {})
                    TvButton(text = stringResource(R.string.tv_action_video_options), onClick = {})
                    TvButton(
                        text = stringResource(R.string.action_delete_playlist),
                        onClick = {},
                        icon = { IconDelete() },
                    )
                    TvButton(
                        text = stringResource(R.string.delete),
                        onClick = {},
                        icon = { IconDelete() },
                    )
                }
                Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("@marta_builds", style = MaterialTheme.typography.titleSmall)
                        Text(
                            pluralStringResource(R.plurals.tv_comment_likes, 42, "42"),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            "The part about microlenses at 8:12 finally made this click for me.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Snackbar { Text(stringResource(R.string.tv_added_to_watch_later)) }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99k-tv-caption-sheet", device = TV, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99kTvCaptionSheet() {
        TvTranslateFrame {
            TvCaptionSheet(
                tracks = TranslateSubtitles,
                selected = null,
                onSelect = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99l-tv-search-and-unavailable", device = TV, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99lTvSearchAndUnavailable() {
        TvTranslateFrame {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = TvDimens.SafeHorizontal, vertical = TvDimens.SafeVertical),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Text(
                        stringResource(R.string.tv_section_channels),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        stringResource(R.string.tv_section_videos),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                TvInfoCard(
                    title = stringResource(R.string.tv_search_hint),
                    onClick = {},
                    leading = { IconSearch() },
                )
                TvEmptyState(
                    title = stringResource(R.string.tv_playback_unavailable),
                    isError = true,
                    action = {
                        TvButton(text = stringResource(R.string.retry), onClick = {})
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99m-tv-library-empty", device = TV, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99mTvLibraryEmpty() {
        TvTranslateFrame {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = TvDimens.SafeHorizontal, vertical = TvDimens.SafeVertical),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvScreenHeader(title = stringResource(R.string.saved))
                TvListRow(headline = stringResource(R.string.empty_subscriptions), onClick = {})
                TvListRow(headline = stringResource(R.string.empty_videos), onClick = {})
                TvListRow(headline = stringResource(R.string.empty_history), onClick = {})
                TvListRow(headline = stringResource(R.string.empty_playlists), onClick = {})
                TvListRow(headline = stringResource(R.string.empty_downloads), onClick = {})
            }
        }
    }
}

@Composable
private fun TvTranslateFrame(content: @Composable () -> Unit) {
    PreviewStringCapture {
        MaTvTheme(accent = TvAccent.Red) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(androidx.tv.material3.MaterialTheme.colorScheme.background),
            ) {
                content()
            }
        }
    }
}
