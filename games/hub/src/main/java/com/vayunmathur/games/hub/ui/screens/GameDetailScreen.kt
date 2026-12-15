package com.vayunmathur.games.hub.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.games.hub.MainRoute
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.dao.AchievementWithProgress
import com.vayunmathur.games.hub.data.entities.ActivityEventEntity
import com.vayunmathur.games.hub.data.entities.DailyStreakEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.data.entities.PlaySessionEntity
import com.vayunmathur.games.hub.domain.KnownGames
import com.vayunmathur.games.hub.ui.components.AchievementRow
import com.vayunmathur.games.hub.ui.components.ActivityItemCard
import com.vayunmathur.games.hub.ui.components.StatCard
import com.vayunmathur.games.hub.ui.components.StreakCard
import com.vayunmathur.games.hub.util.formatDurationMs
import com.vayunmathur.games.hub.util.formatPlaytime
import com.vayunmathur.games.hub.util.formatRelativeTime
import com.vayunmathur.games.hub.viewmodel.GameHubViewModel
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedContainer

/** The game id whose detail offers the hub-hosted phone controller. */
private const val KART_GAME_ID = "kart"
private val DETAIL_MAX_WIDTH = 1040.dp

@Composable
fun GameDetailScreen(
    gameId: String,
    viewModel: GameHubViewModel,
    backStack: NavBackStack<MainRoute>,
    modifier: Modifier = Modifier,
) {
    val game by viewModel.getGameFlow(gameId).collectAsStateWithLifecycle(initialValue = null)
    val loadedGameIds by viewModel.loadedGameIds.collectAsStateWithLifecycle()
    val achievements by viewModel.getAchievementsForGameFlow(gameId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val sessions by viewModel.getSessionsForGameFlow(gameId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val activity by viewModel.getActivityForGameFlow(gameId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val dailyStreak by viewModel.getDailyStreakForGameFlow(gameId)
        .collectAsStateWithLifecycle(initialValue = null)

    val pkgSet = remember(game?.packageName) { setOfNotNull(game?.packageName) }
    val iconDrawable = rememberGameIcons(pkgSet)[game?.packageName]
    val packagesByGameId = remember(game?.packageName) {
        game?.packageName?.let { mapOf(gameId to it) }.orEmpty()
    }
    // Off the main thread, re-checked on resume; unknown until then counts as installed.
    val isInstalled = rememberInstalledGameIds(packagesByGameId)?.contains(gameId) ?: true
    val openGame = rememberGameOpener()

    GameDetailScreen(
        gameId = gameId,
        game = game,
        isLoaded = game != null || gameId in loadedGameIds,
        achievements = achievements,
        sessions = sessions,
        activity = activity,
        dailyStreak = dailyStreak,
        isInstalled = isInstalled,
        modifier = modifier,
        iconDrawable = iconDrawable,
        onNavigateBack = { backStack.pop() },
        onPlayOrInstall = { g -> openGame(g.packageName, g.displayName) },
        onPlayOnTv = { backStack.add(MainRoute.PlayOnTv) },
    )
}

@Composable
fun GameDetailScreen(
    gameId: String,
    game: HubGameEntity?,
    isLoaded: Boolean,
    achievements: List<AchievementWithProgress>,
    sessions: List<PlaySessionEntity>,
    activity: List<ActivityEventEntity>,
    dailyStreak: DailyStreakEntity?,
    isInstalled: Boolean,
    modifier: Modifier = Modifier,
    iconDrawable: Drawable? = null,
    onNavigateBack: (() -> Unit)? = null,
    onPlayOrInstall: (HubGameEntity) -> Unit = {},
    onPlayOnTv: () -> Unit = {},
) {
    val expanded = isExpandedWidth()

    AppScaffold(
        title = KnownGames.displayName(gameId, game?.displayName),
        onNavigateBack = onNavigateBack,
        isRefreshing = !isLoaded,
    ) { padding ->
        val g = game
        if (!isLoaded) {
            Box(Modifier.fillMaxSize().padding(padding))
            return@AppScaffold
        }
        if (g == null) {
            EmptyState(
                title = stringResource(R.string.game_not_found),
                modifier = Modifier.fillMaxSize().padding(padding),
            )
            return@AppScaffold
        }
        val iconBmp = remember(iconDrawable) {
            try {
                iconDrawable?.toBitmap(128, 128)
            } catch (e: IllegalArgumentException) {
                Log.error("GameDetailScreen", "Failed to render icon bitmap for $gameId", e)
                null
            }
        }

        DesktopMaxWidthContainer(
            modifier = modifier.padding(padding),
            maxWidth = DETAIL_MAX_WIDTH,
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (expanded) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GameDetailHeader(
                                gameId = gameId,
                                game = g,
                                iconBmp = iconBmp,
                                modifier = Modifier.weight(1f),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onPlayOrInstall(g) }) {
                                    Text(
                                        stringResource(
                                            if (isInstalled) R.string.play_1 else R.string.install_game,
                                            g.displayName,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (gameId == KART_GAME_ID) {
                                    OutlinedButton(onClick = onPlayOnTv) {
                                        Text(stringResource(R.string.play_on_tv))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    item {
                        GameDetailHeader(
                            gameId = gameId,
                            game = g,
                            iconBmp = iconBmp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // Never a dead disabled button: a missing game offers Install (its store listing).
                    item {
                        Button(
                            onClick = { onPlayOrInstall(g) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                stringResource(
                                    if (isInstalled) R.string.play_1 else R.string.install_game,
                                    g.displayName,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    // Kart runs on TV with phones as controllers: the hub hosts the controller pad.
                    if (gameId == KART_GAME_ID) {
                        item {
                            OutlinedButton(
                                onClick = onPlayOnTv,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.play_on_tv))
                            }
                        }
                    }
                }

                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        StatCard(
                            label = stringResource(R.string.playtime),
                            value = formatPlaytime(g.totalPlaytimeMs),
                            modifier = Modifier.weight(1f),
                        )
                        StatCard(
                            label = stringResource(R.string.sessions),
                            value = "${sessions.size}",
                            modifier = Modifier.weight(1f),
                        )
                        StatCard(
                            label = stringResource(R.string.last),
                            value = g.lastPlayedAt?.let { formatRelativeTime(it) }
                                ?: stringResource(R.string.never),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                dailyStreak?.takeIf { it.currentStreak > 0 || it.longestStreak > 0 }?.let { streak ->
                    item {
                        StreakCard(
                            currentStreak = streak.currentStreak,
                            longestStreak = streak.longestStreak,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (achievements.isNotEmpty()) {
                    val unlocked = achievements.count { it.isUnlocked }
                    item {
                        Text(
                            stringResource(R.string.achievements, unlocked, achievements.size),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    if (expanded) {
                        items(
                            achievements.chunked(2),
                            key = { row -> row.joinToString(":") { it.achievementId } },
                        ) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                for (ach in pair) {
                                    AchievementRow(
                                        item = ach,
                                        showGameTag = false,
                                        cardPadding = PaddingValues(0.dp),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    } else {
                        items(achievements, key = { it.achievementId }) { ach ->
                            AchievementRow(item = ach, showGameTag = false)
                        }
                    }
                }

                if (sessions.isNotEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.recent_sessions),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    val recentSessions = sessions.take(10)
                    if (expanded) {
                        items(
                            recentSessions.chunked(2),
                            key = { row -> "sessions-${row.joinToString(":") { "${it.id}" }}" },
                        ) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                for (session in pair) {
                                    SessionRowCard(session, modifier = Modifier.weight(1f))
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    } else {
                        items(recentSessions, key = { "session-${it.id}" }) { session ->
                            SessionRowCard(session, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                if (activity.isNotEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.tab_activity),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    if (expanded) {
                        items(
                            activity.chunked(2),
                            key = { row -> "activity-row-${row.joinToString(":") { "${it.id}" }}" },
                        ) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                for (event in pair) {
                                    ActivityItemCard(
                                        event = event,
                                        gameNames = mapOf(g.gameId to g.displayName),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    } else {
                        items(activity, key = { "activity-${it.id}" }) { event ->
                            ActivityItemCard(
                                event = event,
                                gameNames = mapOf(g.gameId to g.displayName),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GameDetailHeader(
    gameId: String,
    game: HubGameEntity,
    iconBmp: android.graphics.Bitmap?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.sharedContainer("hub-game-$gameId"),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (iconBmp != null) {
                Image(
                    bitmap = iconBmp.asImageBitmap(),
                    contentDescription = game.displayName,
                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)),
                )
            } else {
                Text(
                    text = game.displayName.firstOrNull()?.uppercase() ?: "?",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = game.displayName,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            game.description?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SessionRowCard(
    session: PlaySessionEntity,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatRelativeTime(session.startTime),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = session.durationMs?.let { formatDurationMs(it) }
                    ?: stringResource(R.string.session_in_progress),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
    }
}
