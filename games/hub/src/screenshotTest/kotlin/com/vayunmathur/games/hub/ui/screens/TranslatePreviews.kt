package com.vayunmathur.games.hub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.YUU_STARTER_PRESETS
import com.vayunmathur.games.hub.data.YuuShareCode
import com.vayunmathur.games.hub.data.YuuUiModel
import com.vayunmathur.games.hub.data.dao.AchievementWithProgress
import com.vayunmathur.games.hub.data.entities.ActivityEventEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.data.entities.PlaySessionEntity
import com.vayunmathur.games.hub.ui.components.AvatarIcon
import com.vayunmathur.games.hub.ui.components.LevelBadge
import com.vayunmathur.games.hub.ui.yuu.YuuCategory
import com.vayunmathur.games.hub.ui.yuu.YuuEditorActions
import com.vayunmathur.games.hub.ui.yuu.YuuEditorUiState
import com.vayunmathur.games.hub.ui.yuu.YuuListActions
import com.vayunmathur.games.hub.ui.yuu.YuuListUiState
import com.vayunmathur.games.hub.util.DashboardActions
import com.vayunmathur.games.hub.util.DashboardUiState
import com.vayunmathur.games.hub.util.GamesListActions
import com.vayunmathur.games.hub.util.GamesListUiState
import com.vayunmathur.games.hub.util.ProfileActions
import com.vayunmathur.games.hub.util.ProfileUiState
import com.vayunmathur.games.hub.viewmodel.CrossGameStats
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.sdk.controller.ClientState
import com.vayunmathur.sdk.controller.ControllerHostInfo
import com.vayunmathur.sdk.controller.LobbyState
import com.vayunmathur.sdk.controller.PlayerSlot
import com.vayunmathur.sdk.controller.RumbleFeedback

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

/**
 * Translation-only screenshot previews (`group = "translate"`) for `:games:hub`
 * covering every UI string state not already rendered by [MetadataPreviews]:
 * achievements, activity feed, game detail, dialogs, snackbars,
 * Play-on-TV controller states, and Yuu editor categories.
 */
class TranslatePreviews {
    /** 2026-01-17T12:00Z — fixed, never the wall clock. */
    private val now = 1_768_651_200_000L

    private val games =
        listOf(
            HubGameEntity(
                gameId = "chess",
                packageName = "com.vayunmathur.games.chess",
                displayName = "Chess",
                description = "Classic chess with puzzles and a human-like AI",
                versionName = "1.0",
                registeredAt = now - 28 * DAY,
                lastSeenAt = now - HOUR,
                lastPlayedAt = now - HOUR,
                totalPlaytimeMs = 5 * HOUR + 23 * 60_000L,
                totalSessions = 42,
            ),
            HubGameEntity(
                gameId = "solitaire",
                packageName = "com.vayunmathur.games.solitaire",
                displayName = "Solitaire",
                description = "Classic Klondike",
                registeredAt = now - 18 * DAY,
                lastSeenAt = now - 8 * HOUR,
                lastPlayedAt = now - 8 * HOUR,
                totalPlaytimeMs = 4 * HOUR,
                totalSessions = 51,
            ),
            HubGameEntity(
                gameId = "kart",
                packageName = "com.vayunmathur.games.kart",
                displayName = "Kart",
                description = "Arcade couch-racing on TV with phone controllers",
                registeredAt = now - 7 * DAY,
                lastSeenAt = now - DAY,
                lastPlayedAt = null,
                totalPlaytimeMs = HOUR + 15 * 60_000L,
                totalSessions = 6,
            ),
        )

    private val achievements =
        listOf(
            AchievementWithProgress(
                gameId = "chess",
                achievementId = "chess_grandmaster",
                name = "Grandmaster",
                description = "Win 10 games in a row",
                xpReward = 150,
                targetProgress = 10,
                isSecret = false,
                tier = "GOLD",
                iconResName = null,
                progress = 10,
                isUnlocked = true,
                unlockedAt = now - 2 * HOUR,
            ),
            AchievementWithProgress(
                gameId = "solitaire",
                achievementId = "solitaire_streak",
                name = "Card Shark",
                description = "Win 5 daily challenges",
                xpReward = 75,
                targetProgress = 5,
                isSecret = false,
                tier = "SILVER",
                iconResName = null,
                progress = 2,
                isUnlocked = false,
                unlockedAt = null,
            ),
            AchievementWithProgress(
                gameId = "kart",
                achievementId = "kart_secret",
                name = "Hidden Shortcut",
                description = "Discover the secret track",
                xpReward = 100,
                targetProgress = 1,
                isSecret = true,
                tier = "GOLD",
                iconResName = null,
                progress = 0,
                isUnlocked = false,
                unlockedAt = null,
            ),
        )

    private val stats =
        CrossGameStats(
            totalPlaytimeMs = 14 * HOUR + 38 * 60_000L,
            totalSessions = 159,
            totalGames = 5,
            totalAchievementsUnlocked = 6,
            totalAchievements = 7,
            totalXp = 1225,
            level = 4,
            currentStreak = 5,
            longestStreak = 12,
        )

    @PreviewTest
    @Preview(name = "90-achievements", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90Achievements() {
        DynamicTheme(darkTheme = true) {
            AchievementsScreen(
                allAchievements = achievements,
                games = games,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-achievements-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91AchievementsEmpty() {
        DynamicTheme(darkTheme = true) {
            AchievementsScreen(
                allAchievements = emptyList(),
                games = games,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-activity-feed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ActivityFeed() {
        DynamicTheme(darkTheme = true) {
            ActivityFeedScreen(
                activity =
                    listOf(
                        ActivityEventEntity(
                            id = 1,
                            type = ActivityEventEntity.TYPE_LEVEL_UP,
                            title = "Reached level 4",
                            description = "Casual Gamer",
                            timestamp = now - HOUR,
                        ),
                        ActivityEventEntity(
                            id = 2,
                            type = ActivityEventEntity.TYPE_GAME_REGISTERED,
                            gameId = "kart",
                            title = "Added Kart",
                            description = "New game registered",
                            timestamp = now - 2 * HOUR,
                        ),
                        ActivityEventEntity(
                            id = 3,
                            type = ActivityEventEntity.TYPE_FIRST_PLAY,
                            gameId = "chess",
                            title = "First play: Chess",
                            description = "Started your first match",
                            timestamp = now - 3 * HOUR,
                        ),
                        ActivityEventEntity(
                            id = 4,
                            type = ActivityEventEntity.TYPE_GAME_LAUNCHED,
                            gameId = "solitaire",
                            title = "Launched Solitaire",
                            description = "Opened from GameHub",
                            timestamp = now - 4 * HOUR,
                        ),
                        ActivityEventEntity(
                            id = 5,
                            type = "custom_event",
                            gameId = "chess",
                            title = "Daily summary",
                            description = "Synced progress",
                            timestamp = now - 5 * HOUR,
                        ),
                    ),
                games = games,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-activity-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93ActivityEmpty() {
        DynamicTheme(darkTheme = true) {
            ActivityFeedScreen(
                activity = emptyList(),
                games = games,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-game-detail", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94GameDetail() {
        DynamicTheme(darkTheme = true) {
            GameDetailScreen(
                gameId = "kart",
                game = games[2],
                isLoaded = true,
                achievements = listOf(achievements[0]),
                sessions =
                    listOf(
                        PlaySessionEntity(
                            id = 1,
                            gameId = "kart",
                            sessionId = "sess-1",
                            startTime = now - 15 * 60_000L,
                            endTime = null,
                            durationMs = null,
                        ),
                    ),
                activity =
                    listOf(
                        ActivityEventEntity(
                            id = 1,
                            type = ActivityEventEntity.TYPE_SESSION_COMPLETED,
                            gameId = "kart",
                            title = "Played Kart",
                            description = "Session 20m",
                            timestamp = now - HOUR,
                        ),
                    ),
                dailyStreak = null,
                isInstalled = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-game-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95GameNotFound() {
        DynamicTheme(darkTheme = true) {
            GameDetailScreen(
                gameId = "unknown",
                game = null,
                isLoaded = true,
                achievements = emptyList(),
                sessions = emptyList(),
                activity = emptyList(),
                dailyStreak = null,
                isInstalled = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-dashboard-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96DashboardEmpty() {
        DynamicTheme(darkTheme = true) {
            DashboardScreen(
                state =
                    DashboardUiState(
                        playerName = null,
                        level = 1,
                        title = "Beginner",
                        totalXp = 0,
                        stats = CrossGameStats(),
                        recentlyPlayed = listOf(games[0]),
                        recentActivity = emptyList(),
                        dailyStreakByGame = mapOf("chess" to (5 to 12)),
                        installedGameIds = emptySet(),
                    ),
                actions = DashboardActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-games-first-run", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97GamesFirstRun() {
        DynamicTheme(darkTheme = true) {
            GamesListScreen(
                state =
                    GamesListUiState(
                        games = emptyList(),
                        installedGameIds = setOf("chess"),
                    ),
                actions = GamesListActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-games-search-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98GamesSearchAndMenu() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                GamesListScreen(
                    state =
                        GamesListUiState(
                            games = games,
                            installedGameIds = setOf("chess"),
                        ),
                    actions = GamesListActions.Noop,
                    initialSearch = "zzzz",
                )
                Card(
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 64.dp, end = 12.dp)
                            .width(200.dp),
                ) {
                    Column {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.sort_last_played)) },
                            trailingIcon = { IconCheck() },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.sort_most_played)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.name)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.sort_completion)) },
                            onClick = {},
                        )
                    }
                }
                Snackbar(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(16.dp),
                ) {
                    Text(stringResource(R.string.game_unavailable, "Solitaire"))
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @PreviewTest
    @Preview(name = "991-edit-profile-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview991EditProfileDialog() {
        val avatarChoices =
            listOf(
                "person" to R.string.avatar_person,
                "stadia_controller" to R.string.avatar_controller,
                "emoji_events" to R.string.avatar_trophy,
                "military_tech" to R.string.avatar_shield,
                "star" to R.string.avatar_star,
                "bolt" to R.string.avatar_bolt,
                "local_fire_department" to R.string.avatar_fire,
                "rocket" to R.string.avatar_rocket,
                "diamond" to R.string.avatar_diamond,
                "psychology" to R.string.avatar_face,
                "lightbulb" to R.string.avatar_idea,
                "school" to R.string.avatar_book,
                "workspace_premium" to R.string.avatar_badge,
                "king_bed" to R.string.avatar_rest,
            )
        DynamicTheme(darkTheme = true) {
            ProfileScreen(
                state =
                    ProfileUiState(
                        playerName = "Alex Rivera",
                        avatarSymbol = "stadia_controller",
                        level = 4,
                        title = "Casual Gamer",
                        totalXp = 1225,
                        stats = stats,
                    ),
                actions = ProfileActions.Noop,
            )
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.edit_profile)) },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = "Alex Rivera",
                            onValueChange = {},
                            label = { Text(stringResource(R.string.display_name)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            stringResource(R.string.avatar),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            avatarChoices.forEach { (symbol, labelRes) ->
                                FilterChip(
                                    selected = symbol == "stadia_controller",
                                    onClick = {},
                                    label = { Text(stringResource(labelRes)) },
                                    leadingIcon = { AvatarIcon(symbol = symbol) },
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {}) { Text(stringResource(R.string.save)) }
                },
                dismissButton = {
                    TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "992-profile-badges", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview992ProfileBadges() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.tab_profile)) { padding ->
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LevelBadge(level = 4, large = true)
                            Text(
                                text = "Alex Rivera",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.you),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "993-controller-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview993ControllerErrors() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.play_on_tv)) { padding ->
                ControllerPad(
                    state =
                        ControllerPadState(
                            clientState = ClientState.FAILED,
                            hosts = emptyList(),
                            localNetworkBlocked = false,
                        ),
                    onConnect = {},
                    onProveCode = {},
                    onJoin = {},
                    onInput = { _, _, _, _ -> },
                    onLeave = {},
                    onRescan = {},
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "994-controller-blocked-full", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview994ControllerBlockedFull() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.play_on_tv)) { padding ->
                ControllerPad(
                    state =
                        ControllerPadState(
                            clientState = ClientState.IDLE,
                            localNetworkBlocked = true,
                            hosts =
                                listOf(
                                    ControllerHostInfo(
                                        id = "tv-2",
                                        instanceName = "Den TV",
                                        friendlyName = "Den TV",
                                        host = "192.168.1.25",
                                        port = 5277,
                                        protocolVersion = 1,
                                        gameId = "kart",
                                        playerCount = 4,
                                        capacity = 4,
                                        track = "Sunset Circuit",
                                    ),
                                ),
                        ),
                    onConnect = {},
                    onProveCode = {},
                    onJoin = {},
                    onInput = { _, _, _, _ -> },
                    onLeave = {},
                    onRescan = {},
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "995-controller-pin", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview995ControllerPin() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.play_on_tv)) { padding ->
                ControllerPad(
                    state = ControllerPadState(clientState = ClientState.AWAITING_CODE),
                    onConnect = {},
                    onProveCode = {},
                    onJoin = {},
                    onInput = { _, _, _, _ -> },
                    onLeave = {},
                    onRescan = {},
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "996-controller-name", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview996ControllerName() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.play_on_tv)) { padding ->
                ControllerPad(
                    state =
                        ControllerPadState(
                            clientState = ClientState.PAIRED,
                            lobby =
                                LobbyState(
                                    slots =
                                        listOf(
                                            PlayerSlot("p1", "Ada", remote = true),
                                            PlayerSlot("p2", "Grace", remote = false),
                                        ),
                                    gameId = "kart",
                                ),
                        ),
                    onConnect = {},
                    onProveCode = {},
                    onJoin = {},
                    onInput = { _, _, _, _ -> },
                    onLeave = {},
                    onRescan = {},
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "997-controller-seated", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview997ControllerSeated() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.play_on_tv)) { padding ->
                ControllerPad(
                    state =
                        ControllerPadState(
                            clientState = ClientState.JOINED,
                            lobby =
                                LobbyState(
                                    slots =
                                        listOf(
                                            PlayerSlot("p1", "Ada", remote = true),
                                            PlayerSlot("p2", "Grace", remote = false),
                                        ),
                                    gameId = "",
                                    racing = true,
                                ),
                            lastRumble = RumbleFeedback(durationMs = 120),
                        ),
                    onConnect = {},
                    onProveCode = {},
                    onJoin = {},
                    onInput = { _, _, _, _ -> },
                    onLeave = {},
                    onRescan = {},
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "997b-controller-kart-deck", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview997bControllerKartDeck() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.play_on_tv)) { padding ->
                ControllerPad(
                    state =
                        ControllerPadState(
                            clientState = ClientState.JOINED,
                            localPlayerId = "p1",
                            latencyMs = 12,
                            lobby =
                                LobbyState(
                                    slots =
                                        listOf(
                                            PlayerSlot("p1", "Alex", remote = true),
                                            PlayerSlot("p2", "Sam", remote = false),
                                        ),
                                    gameId = "kart",
                                    racing = true,
                                ),
                            lastRumble = RumbleFeedback(durationMs = 140),
                        ),
                    onConnect = {},
                    onProveCode = {},
                    onJoin = {},
                    onInput = { _, _, _, _ -> },
                    onLeave = {},
                    onRescan = {},
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "997c-controller-kart-connected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview997cControllerKartConnected() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.play_on_tv)) { padding ->
                ControllerPad(
                    state =
                        ControllerPadState(
                            clientState = ClientState.JOINED,
                            localPlayerId = "p2",
                            latencyMs = null,
                            lobby =
                                LobbyState(
                                    slots =
                                        listOf(
                                            PlayerSlot("p1", "Alex", remote = false),
                                            PlayerSlot("p2", "Sam", remote = true),
                                        ),
                                    gameId = "kart",
                                    racing = false,
                                ),
                        ),
                    onConnect = {},
                    onProveCode = {},
                    onJoin = {},
                    onInput = { _, _, _, _ -> },
                    onLeave = {},
                    onRescan = {},
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "998-yuu-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview998YuuMenu() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                YuuScreen(
                    state =
                        YuuListUiState(
                            yuus =
                                listOf(
                                    YuuUiModel(
                                        1,
                                        "Alex",
                                        YUU_STARTER_PRESETS[0].config,
                                        isProfile = true,
                                        updatedAt = now,
                                    ),
                                    YuuUiModel(
                                        2,
                                        "Sam",
                                        YUU_STARTER_PRESETS[1].config,
                                        isProfile = false,
                                        updatedAt = now,
                                    ),
                                ),
                            profileYuuId = 1,
                        ),
                    actions = YuuListActions.Noop,
                )
                Card(
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 80.dp, end = 16.dp)
                            .width(220.dp),
                ) {
                    Column {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.yuu_edit)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.duplicate)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.yuu_share_code_action)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.set_as_profile_avatar)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.remove_profile_avatar)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete)) },
                            onClick = {},
                        )
                    }
                }
                Snackbar(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(16.dp),
                ) {
                    Text(stringResource(R.string.yuu_share_copied))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "999a-yuu-editor-face-bottom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999aYuuEditorFaceBottom() {
        DynamicTheme(darkTheme = true) {
            YuuEditorScreen(
                state = YuuEditorUiState(initialName = ""),
                actions = YuuEditorActions.Noop,
                initialCategory = YuuCategory.Face,
                initialNameError = true,
                initialOptionsScrollPx = 900,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999b-yuu-editor-hair", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999bYuuEditorHair() {
        DynamicTheme(darkTheme = true) {
            YuuEditorScreen(
                state = YuuEditorUiState(initialName = "Alex"),
                actions = YuuEditorActions.Noop,
                initialCategory = YuuCategory.Hair,
                initialOptionsScrollPx = 600,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999c-yuu-editor-eyes-top", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999cYuuEditorEyesTop() {
        DynamicTheme(darkTheme = true) {
            YuuEditorScreen(
                state = YuuEditorUiState(initialName = "Alex"),
                actions = YuuEditorActions.Noop,
                initialCategory = YuuCategory.Eyes,
                initialOptionsScrollPx = 400,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999d-yuu-editor-eyes-bottom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999dYuuEditorEyesBottom() {
        DynamicTheme(darkTheme = true) {
            YuuEditorScreen(
                state = YuuEditorUiState(initialName = "Alex"),
                actions = YuuEditorActions.Noop,
                initialCategory = YuuCategory.Eyes,
                initialOptionsScrollPx = 1500,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999e-yuu-editor-mouth-top", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999eYuuEditorMouthTop() {
        DynamicTheme(darkTheme = true) {
            YuuEditorScreen(
                state = YuuEditorUiState(initialName = "Alex"),
                actions = YuuEditorActions.Noop,
                initialCategory = YuuCategory.Mouth,
                initialOptionsScrollPx = 350,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999f-yuu-editor-mouth-bottom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999fYuuEditorMouthBottom() {
        DynamicTheme(darkTheme = true) {
            YuuEditorScreen(
                state = YuuEditorUiState(initialName = "Alex"),
                actions = YuuEditorActions.Noop,
                initialCategory = YuuCategory.Mouth,
                initialOptionsScrollPx = 1350,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999g-yuu-editor-accessories-top", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999gYuuEditorAccessoriesTop() {
        DynamicTheme(darkTheme = true) {
            YuuEditorScreen(
                state = YuuEditorUiState(initialName = "Alex"),
                actions = YuuEditorActions.Noop,
                initialCategory = YuuCategory.Accessories,
                initialOptionsScrollPx = 0,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999h-yuu-editor-accessories-bottom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999hYuuEditorAccessoriesBottom() {
        DynamicTheme(darkTheme = true) {
            YuuEditorScreen(
                state = YuuEditorUiState(initialName = "Alex"),
                actions = YuuEditorActions.Noop,
                initialCategory = YuuCategory.Accessories,
                initialOptionsScrollPx = 1050,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999i-yuu-editor-outfit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999iYuuEditorOutfit() {
        DynamicTheme(darkTheme = true) {
            YuuEditorScreen(
                state = YuuEditorUiState(initialName = "Alex"),
                actions = YuuEditorActions.Noop,
                initialCategory = YuuCategory.Outfit,
                initialOptionsScrollPx = 280,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999j-yuu-delete-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999jYuuDeleteDialog() {
        DynamicTheme(darkTheme = true) {
            YuuDeleteDialog(
                yuuName = "Alex",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "999k-yuu-export-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999kYuuExportDialog() {
        DynamicTheme(darkTheme = true) {
            YuuExportCodeDialog(
                yuu = YuuUiModel(1, "Alex", YUU_STARTER_PRESETS[0].config, isProfile = true, updatedAt = now),
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "999l-yuu-import-valid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999lYuuImportValid() {
        val code = YuuShareCode.encode("Explorer", YUU_STARTER_PRESETS[0].config)
        DynamicTheme(darkTheme = true) {
            YuuImportCodeDialog(
                onImport = { _, _ -> },
                onDismiss = {},
                initialCode = code,
            )
        }
    }

    @PreviewTest
    @Preview(name = "999m-yuu-import-invalid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999mYuuImportInvalid() {
        DynamicTheme(darkTheme = true) {
            YuuImportCodeDialog(
                onImport = { _, _ -> },
                onDismiss = {},
                initialCode = "not-a-valid-code",
            )
        }
    }
}
