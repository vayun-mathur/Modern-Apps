package com.vayunmathur.photos.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.photos.R
import com.vayunmathur.photos.Route
import com.vayunmathur.photos.platform.PeopleUiState
import com.vayunmathur.photos.platform.PersonCluster
import com.vayunmathur.photos.platform.pushPhoto

/** The people grid, with no dependency on the ViewModel so it can be rendered from a `@Preview`. */
@Composable
fun PeopleScreen(
    backStack: NavBackStack<Route>,
    state: PeopleUiState,
    /**
     * How a cluster paints its representative face. Previews pass a placeholder: the real
     * one crops a MediaStore image, which Layoutlib cannot decode.
     */
    faceThumbnail: @Composable (PersonCluster, Modifier) -> Unit = { person, modifier -> FaceThumbnail(person, modifier) },
    /**
     * Name (or rename) a cluster or merged group. Opens the contact picker, which
     * needs an activity-result launcher, so the binder owns it — a preview renders
     * the labels fine with the no-op default.
     */
    onNameClick: (PersonCluster) -> Unit = {},
    /** Merge [sourceId] onto [targetId] when a face tile is dropped on another. */
    onMerge: (sourceId: Long, targetId: Long) -> Unit = { _, _ -> },
    /** Losslessly ungroup a merged face group back into its constituent clusters. */
    onUngroup: (groupId: Long) -> Unit = {},
    /** Persist a new People-grid order after drag-reordering. */
    onReorder: (orderedIds: List<Long>) -> Unit = {},
) {
    // Show progress while there are still photos left to scan (or the worker is
    // actively running); it disappears on its own once everything is scanned.
    val showProgress = state.faceTargetCount > 0 &&
        (state.indexing || state.faceScannedCount < state.faceTargetCount)

    AppScaffold(
        topBar = {},
        bottomBar = { NavigationBar(Route.People, backStack) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (!state.modelsAvailable) {
                EmptyState(
                    title = stringResource(R.string.people_model_missing),
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(Modifier.fillMaxSize()) {
                    if (showProgress) {
                        FaceIndexingProgress(done = state.faceScannedCount, total = state.faceTargetCount)
                    }
                    if (state.people.isNotEmpty()) {
                        PeopleGrid(
                            people = state.people,
                            modifier = Modifier.weight(1f),
                            faceThumbnail = faceThumbnail,
                            onNameClick = onNameClick,
                            onMerge = onMerge,
                            onUngroup = onUngroup,
                            onReorder = onReorder,
                            onClick = { person ->
                                backStack.pushPhoto(Route.PhotoPage(person.coverPhoto.id, com.vayunmathur.photos.domain.PhotoSource.Person(person.id)))
                            },
                        )
                    } else {
                        EmptyState(
                            title = stringResource(
                                if (showProgress) R.string.people_scanning else R.string.people_empty
                            ),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}
