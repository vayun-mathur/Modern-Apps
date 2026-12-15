package com.vayunmathur.games.hub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.games.hub.MainRoute
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.entities.ActivityEventEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.ui.components.ActivityItemCard
import com.vayunmathur.games.hub.viewmodel.GameHubViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.util.NavBackStack

private val ACTIVITY_MAX_WIDTH = 840.dp

@Composable
fun ActivityFeedScreen(
    viewModel: GameHubViewModel,
    modifier: Modifier = Modifier,
    backStack: NavBackStack<MainRoute>? = null,
    onGameClick: ((String) -> Unit)? = null,
) {
    val activity by viewModel.allActivityFlow.collectAsStateWithLifecycle()
    val games by viewModel.gamesFlow.collectAsStateWithLifecycle()
    ActivityFeedScreen(
        activity = activity,
        games = games,
        modifier = modifier,
        backStack = backStack,
        onGameClick = onGameClick,
    )
}

@Composable
fun ActivityFeedScreen(
    activity: List<ActivityEventEntity>,
    games: List<HubGameEntity>,
    modifier: Modifier = Modifier,
    backStack: NavBackStack<MainRoute>? = null,
    onGameClick: ((String) -> Unit)? = null,
) {
    val gameNames = remember(games) { games.associate { it.gameId to it.displayName } }

    AppScaffold(
        title = stringResource(R.string.tab_activity),
        navigationIcon = { backStack?.let { IconNavigation(it) } },
    ) { padding ->
        if (activity.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.no_activity_yet_start_playing_games_to_s),
                modifier = modifier.fillMaxSize().padding(padding),
            )
        } else {
            DesktopMaxWidthContainer(
                modifier = modifier.padding(padding),
                maxWidth = ACTIVITY_MAX_WIDTH,
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(activity, key = { it.id }) { event ->
                        ActivityItemCard(
                            event = event,
                            onGameClick = onGameClick,
                            gameNames = gameNames,
                        )
                    }
                }
            }
        }
    }
}
