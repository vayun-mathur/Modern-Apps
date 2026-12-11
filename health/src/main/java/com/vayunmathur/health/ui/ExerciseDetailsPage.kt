package com.vayunmathur.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.health.data.Record
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExerciseDetailsPage(backStack: NavBackStack<Route>, viewModel: HealthViewModel) {
    val records by remember { viewModel.getAllRecordsOfType(RecordType.Exercise) }.collectAsState(emptyList())
    val hasLoaded by viewModel.hasLoadedRecords.collectAsState()

    AppScaffold(
        isRefreshing = !hasLoaded,
        title = {
            Text(
                stringResource(R.string.metric_exercise_duration),
                modifier = Modifier.sharedText("health-metric-label-EXERCISE"),
            )
        },
        onNavigateBack = { backStack.pop() },
    ) { padding ->
        if (!hasLoaded && records.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding))
        } else if (records.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.no_workouts),
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            ExerciseDetailsContent(
                records = records,
                topPadding = padding.calculateTopPadding(),
                bottomPadding = padding.calculateBottomPadding() + 24.dp,
            )
        }
    }
}

/** Stateless exercise history: one session card per record (adaptive grid on expanded widths). */
@Composable
internal fun ExerciseDetailsContent(
    records: List<Record>,
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 24.dp,
) {
    if (isExpandedWidth()) {
        Box(
            modifier = Modifier.fillMaxSize().padding(top = topPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyVerticalGrid(
                columns = adaptiveGridCells(minCellSize = 360.dp),
                modifier = Modifier.widthIn(max = 1120.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                gridItems(records, key = { it.primaryKey }) { record ->
                    ExerciseSessionCard(record)
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(top = topPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(records, key = { it.primaryKey }) { record ->
                ExerciseSessionCard(record)
            }
        }
    }
}
