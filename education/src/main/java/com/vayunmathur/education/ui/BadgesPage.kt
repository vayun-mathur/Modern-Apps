package com.vayunmathur.education.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.Band
import com.vayunmathur.education.platform.EducationAchievements
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.util.AchievementStatus
import com.vayunmathur.library.util.NavBackStack

/** Badges (Explorer/Scholar) / stickers (K-2) gallery. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BadgesPage(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
) {
    val learner by viewModel.learner.collectAsStateWithLifecycle()
    val band = viewModel.bandOf(learner)
    val statuses by remember { viewModel.badgeStatuses() }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    BadgesContent(
        backStack = backStack,
        isK2 = band == Band.K2,
        statuses = statuses,
    )
}

/** Stateless badges content: the route entry supplies achievement statuses. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BadgesContent(
    backStack: NavBackStack<Route>,
    isK2: Boolean,
    statuses: List<AchievementStatus>,
) {
    AppScaffold(
        title = if (isK2) stringResource(R.string.my_stickers) else stringResource(R.string.badges),
        backStack = backStack,
    ) { padding ->
        LazyVerticalGrid(
            columns = adaptiveGridCells(minCellSize = 280.dp),
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(statuses, key = { it.achievement.id }) { status ->
                BadgeRow(status)
            }
        }
    }
}

@Composable
private fun BadgeRow(status: AchievementStatus) {
    val sticker = EducationAchievements.STICKERS[status.achievement.id] ?: "🏅"
    val unlocked = status.isUnlocked
    val badgeState =
        if (unlocked) {
            stringResource(R.string.badge_unlocked)
        } else {
            stringResource(R.string.badge_locked)
        }
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    stateDescription = badgeState
                },
        colors =
            if (unlocked) {
                CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            } else {
                CardDefaults.cardColors()
            },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                if (unlocked) sticker else "🔒",
                fontSize = 40.sp,
                modifier =
                    Modifier
                        .size(48.dp)
                        .clearAndSetSemantics {},
                textAlign = TextAlign.Center,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    status.achievement.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    status.achievement.description,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color =
                        if (unlocked) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
                val target = status.achievement.targetProgress
                if (!unlocked && target > 1) {
                    LinearProgressIndicator(
                        progress = { (status.progress.toFloat() / target).coerceIn(0f, 1f) },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                    )
                    Text(
                        "${status.progress.coerceAtMost(target)} / $target",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
