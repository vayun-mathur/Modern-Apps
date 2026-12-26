package com.vayunmathur.launcher.ui

// SCAFFOLD SEARCH EXCEPTION: app-drawer overlay over the home screen (not a scaffold screen); apps must stay draggable into the home gesture root

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.launcher.R
import com.vayunmathur.launcher.domain.Launcher3Geometry
import com.vayunmathur.launcher.platform.DrawerActions
import com.vayunmathur.launcher.platform.DrawerUiState
import com.vayunmathur.launcher.ui.components.FastScrollStrip
import com.vayunmathur.launcher.ui.components.StockSearchPill
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.WindowWidthClass
import com.vayunmathur.library.ui.currentWindowWidthClass
import kotlinx.coroutines.launch

/**
 * The app drawer, as an overlay over the home screen rather than a separate destination.
 *
 * That is the whole reason it is not a nav route: an app has to be draggable straight out of here
 * and onto the grid, and a drag cannot survive crossing two destinations. Drawn inside the home
 * screen's gesture-owning root, every icon here registers with the same
 * [com.vayunmathur.launcher.ui.components.LauncherDragController] as a workspace item does — with
 * a null `itemId`, which is what marks it as something to insert rather than move. Launcher3
 * places AllApps in its `DragLayer` for exactly the same reason.
 *
 * A [LazyVerticalGrid] here, unlike the home screen: the drawer really is a flowing list of
 * uniform 1x1 items, which is what a lazy grid is for. The row spans and absolute cell
 * coordinates that rule it out for the workspace simply do not arise.
 *
 * [gridState] is hoisted because the home screen's gesture owner needs it: a downward swipe closes
 * the drawer, but only from the top of this list — anywhere else that swipe is this list's own
 * scrolling. [draggable] is false while the drawer is only part-way up, so a long press cannot pick
 * an app out of a drawer that is barely on screen. [strip] is hoisted for the same reason and is the
 * more delicate of the two: see [FastScrollStrip].
 */
@Composable
fun DrawerContent(
    state: DrawerUiState,
    actions: DrawerActions,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
    draggable: Boolean = true,
    strip: FastScrollStrip? = null,
    onDismiss: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var showWork by rememberSaveable { mutableStateOf(false) }
    val widthClass = currentWindowWidthClass()
    val drawerColumns = Launcher3Geometry.adaptiveAllAppsColumns(
        workspaceColumns = state.columns,
        isMedium = widthClass == WindowWidthClass.Medium,
        isExpanded = widthClass == WindowWidthClass.Expanded,
    )
    val contentMaxWidth = if (state.listLayout) {
        DesktopContentMaxWidth
    } else {
        Launcher3Geometry.TabletWorkspaceMaxWidthDp.dp
    }

    BackHandler(enabled = true) { onDismiss() }

    // Work apps are a separate tab rather than mixed in, as Launcher3 does: they are a different
    // profile with different rules, and a personal and a work copy of one app are otherwise two
    // identical rows next to each other. Active search spans both profiles so searching for a work
    // app from the Personal tab still surfaces matches instead of saying "No apps match".
    val searching = state.query.isNotBlank()
    val hasWork = !searching && state.apps.any { it.isWorkProfile }
    val work = hasWork && showWork
    val apps = if (hasWork) state.apps.filter { it.isWorkProfile == work } else state.apps

    // Reset scroll position when the query or profile tab changes so clearing a search does not
    // leave the keyed LazyVerticalGrid anchored partway down the full app list.
    LaunchedEffect(state.query, work) {
        if (gridState.firstVisibleItemIndex != 0 || gridState.firstVisibleItemScrollOffset != 0) {
            gridState.scrollToItem(0)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            // A sheet with rounded top corners, not a full-bleed fill: the wallpaper stays visible
            // at the corners, which is what says this is something pulled up over the workspace
            // rather than a different screen. The blur behind it is the window's own, since a sheet
            // in the same window cannot blur what is behind that window by itself.
            .clip(RoundedCornerShape(topStart = SHEET_CORNER, topEnd = SHEET_CORNER))
            // Stock all-apps is opaque: `allAppsScrimColor` resolves to the
            // surface-dim colour, not a translucent sheet over the wallpaper.
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            // Launcher3 all-apps header: no drag handle on this surface (the
            // handle belongs to the widget-picker sheet); the search field
            // sits under all_apps_header_top_padding with its own pill.
            StockSearchPill(
                value = state.query,
                onValueChange = actions::setQuery,
                placeholder = stringResource(R.string.search),
                modifier = Modifier
                    .widthIn(max = DesktopContentMaxWidth)
                    .align(Alignment.CenterHorizontally)
                    .padding(
                        start = Spacing.lg,
                        end = Spacing.lg,
                        top = Launcher3Geometry.AllAppsHeaderTopPaddingDp.dp,
                        bottom = Launcher3Geometry.AllAppsHeaderBottomPaddingDp.dp,
                    )
                    .fillMaxWidth(),
            )

            // Predictions are about reaching for something without looking; a filtered list is
            // already the user telling us what they want, so the row would be in the way.
            if (state.query.isBlank() && !work && state.predictions.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .widthIn(max = contentMaxWidth)
                        .fillMaxWidth()
                        .align(Alignment.CenterHorizontally),
                ) {
                    PredictionsRow(state, actions, draggable)
                }
                // Launcher3's apps divider: a centred 128x2dp rule
                // (all_apps_divider_width/height) in a 17dp-tall slot
                // (all_apps_prediction_row_divider_height).
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Launcher3Geometry.PredictionDividerHeightDp.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(
                                width = Launcher3Geometry.AllAppsDividerWidthDp.dp,
                                height = Launcher3Geometry.AllAppsDividerHeightDp.dp,
                            )
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                }
            }

            if (hasWork) {
                // PersonalWorkSlidingTabStrip: two pill buttons, 48dp tall
                // (all_apps_header_pill_height), 14sp, under an 8dp top margin.
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier
                        .widthIn(max = DesktopContentMaxWidth)
                        .align(Alignment.CenterHorizontally)
                        .fillMaxWidth()
                        .padding(
                            top = Launcher3Geometry.AllAppsTabsMarginTopDp.dp,
                            start = Spacing.lg,
                            end = Spacing.lg,
                        )
                        .height(Launcher3Geometry.AllAppsHeaderPillHeightDp.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(
                        Launcher3Geometry.AllAppsTabsMarginTopDp.dp,
                    ),
                ) {
                    listOf(false, true).forEach { isWork ->
                        val selectedTab = work == isWork
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .clip(
                                    RoundedCornerShape(
                                        Launcher3Geometry.AllAppsHeaderPillRadiusDp.dp,
                                    ),
                                )
                                .background(
                                    if (selectedTab) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                )
                                .selectable(
                                    selected = selectedTab,
                                    role = Role.Tab,
                                    onClick = { showWork = isWork },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (isWork) "Work" else "Personal",
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (selectedTab) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }

            // Only on a build that can actually pause the profile, which is a privileged one. See
            // com.vayunmathur.launcher.platform.LauncherPrivilege.
            if (work) {
                state.workPaused?.let { paused ->
                    Box(
                        modifier = Modifier
                            .widthIn(max = DesktopContentMaxWidth)
                            .fillMaxWidth()
                            .align(Alignment.CenterHorizontally),
                    ) {
                        SettingsSwitchRow(
                            title = "Pause work apps",
                            supportingText = "Pauses work apps and notifications",
                            checked = paused,
                            onCheckedChange = actions::setWorkPaused,
                        )
                    }
                }
            }

            if (apps.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (state.loading) {
                        Text("Loading…")
                    } else {
                        Text(
                            if (state.query.isBlank()) "No apps found"
                            else "No apps match \"${state.query}\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(horizontal = Spacing.lg)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
                return@Column
            }

            Box(modifier = Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    // One column is what makes this a list: the same lazy grid, the same hoisted
                    // state, so the swipe-to-close gesture and the fast scroller carry over
                    // untouched rather than needing a second code path for a LazyColumn.
                    columns =
                        if (state.listLayout) GridCells.Fixed(1)
                        else GridCells.Fixed(drawerColumns),
                    state = gridState,
                    contentPadding = PaddingValues(
                        horizontal = Launcher3Geometry.WorkspaceEdgeMarginDp.dp,
                        vertical = Spacing.sm,
                    ),
                    modifier = Modifier
                        .widthIn(max = contentMaxWidth)
                        .fillMaxSize()
                        .align(Alignment.TopCenter),
                ) {
                    items(apps, key = { "${it.key.componentName.flattenToShortString()}|${it.key.profileSerial}" }) { app ->
                        DrawerCell(
                            app = app,
                            state = state,
                            actions = actions,
                            draggable = draggable,
                            listLayout = state.listLayout,
                        )
                    }
                }

                // Overlaid on the grid's right edge rather than beside it, which is what Launcher3's
                // negative `fastscroll_end_margin` achieves: the strip is a wide touch region, and
                // letting it take layout space costs the grid a whole column.
                //
                // Only useful on an unfiltered list; once a query has cut it down, scrolling is
                // short and the strip is noise.
                if (state.query.isBlank()) {
                    FastScrollThumb(
                        apps = apps,
                        strip = strip,
                        gridState = gridState,
                        onJump = { index -> scope.launch { gridState.scrollToItem(index) } },
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }

                strip?.active?.let { fraction ->
                    LetterBubble(apps = apps, fraction = fraction)
                }
            }
        }
    }
}

/** The corner radius of the sheet the drawer is drawn as. */
private val SHEET_CORNER = 28.dp
