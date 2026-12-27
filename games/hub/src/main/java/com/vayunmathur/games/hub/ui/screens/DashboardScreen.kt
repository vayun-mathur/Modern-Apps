package com.vayunmathur.games.hub.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.BuildConfig
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.data.entities.encode
import com.vayunmathur.games.hub.ui.components.ActivityItemCard
import com.vayunmathur.games.hub.ui.components.AvatarBadge
import com.vayunmathur.games.hub.ui.components.GameCard
import com.vayunmathur.games.hub.ui.components.StatCard
import com.vayunmathur.games.hub.ui.components.StreakCard
import com.vayunmathur.games.hub.ui.components.XpProgressBar
import com.vayunmathur.games.hub.ui.components.YuuPortrait
import com.vayunmathur.games.hub.ui.yuu.DASHBOARD_SURFACE_ID
import com.vayunmathur.games.hub.util.DashboardActions
import com.vayunmathur.games.hub.util.DashboardUiState
import com.vayunmathur.games.hub.util.formatPlaytime
import com.vayunmathur.library.avatar.components.YuuAvatar3D
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.sharedContainer

private val DASHBOARD_MAX_WIDTH = 1080.dp

/**
 * The dashboard, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 *
 * [iconFor] and [topBarActions] are the two things that genuinely need a device: installed
 * app icons, and the backup menu's file pickers (which need an Activity). Both default to
 * nothing so a preview can leave them out.
 *
 * [ownsGameMorphKeys] is false while the Games tab is the settled page: the same game appears in
 * both tabs, so only one of the two may be the origin of the morph into the game's detail page.
 */
@Composable
fun DashboardScreen(
    state: DashboardUiState,
    actions: DashboardActions,
    modifier: Modifier = Modifier,
    iconFor: (HubGameEntity) -> Drawable? = { null },
    ownsGameMorphKeys: Boolean = true,
    topBarActions: @Composable RowScope.() -> Unit = {},
) {
    val expanded = isExpandedWidth()
    val hasStreak = state.stats.currentStreak > 0 || state.stats.longestStreak > 0

    AppScaffold(
        title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold) },
        actions = topBarActions,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = modifier.padding(padding),
            maxWidth = DASHBOARD_MAX_WIDTH,
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(16.dp),
            ) {
                if (expanded && hasStreak) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            DashboardProfileCard(state, actions, modifier = Modifier.weight(1.4f))
                            StreakCard(
                                currentStreak = state.stats.currentStreak,
                                longestStreak = state.stats.longestStreak,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                } else {
                    item {
                        DashboardProfileCard(state, actions, modifier = Modifier.fillMaxWidth())
                    }
                    if (hasStreak) {
                        item {
                            StreakCard(
                                currentStreak = state.stats.currentStreak,
                                longestStreak = state.stats.longestStreak,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatCard(
                            label = stringResource(R.string.playtime),
                            value = formatPlaytime(state.stats.totalPlaytimeMs),
                            modifier = Modifier.weight(1f),
                        )
                        StatCard(
                            label = stringResource(R.string.tab_games),
                            value = "${state.stats.totalGames}",
                            modifier = Modifier.weight(1f),
                        )
                        StatCard(
                            label = stringResource(R.string.achievements_for),
                            value = "${state.stats.totalAchievementsUnlocked}/${state.stats.totalAchievements}",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (BuildConfig.DEV_BUILD) {
                    item {
                        Card(onClick = actions::openController, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.connect_to_tv),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        stringResource(R.string.connect_to_tv_subtitle),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.recentlyPlayed.isNotEmpty()) {
                    item {
                        DashboardSectionHeader(
                            title = stringResource(R.string.continue_playing),
                            onSeeAll = actions::openGamesList,
                        )
                    }
                    if (expanded) {
                        items(state.recentlyPlayed.chunked(2), key = { row ->
                            row.joinToString(":") { it.gameId }
                        }) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                for (game in pair) {
                                    GameCard(
                                        game = game,
                                        isInstalled = game.gameId in state.installedGameIds,
                                        achievementProgress = state.achievementProgressByGame[game.gameId],
                                        dailyStreak = state.dailyStreakByGame[game.gameId],
                                        iconDrawable = iconFor(game),
                                        onClick = { actions.openGame(game.gameId) },
                                        onPlay = { actions.playGame(game) },
                                        modifier =
                                            Modifier.weight(1f).then(
                                                if (!ownsGameMorphKeys) {
                                                    Modifier
                                                } else {
                                                    Modifier.sharedContainer("hub-game-${game.gameId}")
                                                },
                                            ),
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    } else {
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(state.recentlyPlayed, key = { it.gameId }) { game ->
                                    GameCard(
                                        game = game,
                                        isInstalled = game.gameId in state.installedGameIds,
                                        achievementProgress = state.achievementProgressByGame[game.gameId],
                                        dailyStreak = state.dailyStreakByGame[game.gameId],
                                        iconDrawable = iconFor(game),
                                        onClick = { actions.openGame(game.gameId) },
                                        onPlay = { actions.playGame(game) },
                                        modifier =
                                            Modifier.fillParentMaxWidth(0.85f).then(
                                                if (!ownsGameMorphKeys) {
                                                    Modifier
                                                } else {
                                                    Modifier.sharedContainer("hub-game-${game.gameId}")
                                                },
                                            ),
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.recentActivity.isNotEmpty()) {
                    item {
                        DashboardSectionHeader(
                            title = stringResource(R.string.recent_activity),
                            onSeeAll = actions::openActivity,
                        )
                    }
                    val recent = state.recentActivity.take(5)
                    if (expanded) {
                        items(recent.chunked(2), key = { row ->
                            "act-${row.joinToString(":") { "${it.id}" }}"
                        }) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                for (event in pair) {
                                    ActivityItemCard(
                                        event = event,
                                        onGameClick = actions::openGame,
                                        gameNames = state.gameNames,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    } else {
                        items(recent, key = { it.id }) { event ->
                            ActivityItemCard(
                                event = event,
                                onGameClick = actions::openGame,
                                gameNames = state.gameNames,
                            )
                        }
                    }
                } else {
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                stringResource(R.string.no_activity_yet_play_a_game),
                                modifier = Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            // First run: point at the Games tab, which lists games to install.
                            if (state.stats.totalGames == 0) {
                                TextButton(
                                    onClick = actions::openGamesList,
                                    modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
                                ) {
                                    Text(stringResource(R.string.browse_games))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardProfileCard(
    state: DashboardUiState,
    actions: DashboardActions,
    modifier: Modifier = Modifier,
) {
    Card(onClick = actions::openProfile, modifier = modifier) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.profileYuu != null) {
                YuuAvatar3D(
                    configJson = state.profileYuu.config.encode(),
                    poseId = state.profileYuu.config.poseId,
                    surfaceId = DASHBOARD_SURFACE_ID,
                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)),
                    fallback = { YuuPortrait(state.profileYuu.config, Modifier.fillMaxSize()) },
                )
            } else {
                AvatarBadge(symbol = state.avatarSymbol, large = true)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = state.playerName ?: stringResource(R.string.player),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // No separate title line: XpProgressBar's header already reads
                // "Level N • <title>", so a second copy only repeated it (#ux-audit).
                XpProgressBar(totalXp = state.totalXp, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun DashboardSectionHeader(
    title: String,
    onSeeAll: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        TextButton(onClick = onSeeAll) { Text(stringResource(R.string.see_all)) }
    }
}
