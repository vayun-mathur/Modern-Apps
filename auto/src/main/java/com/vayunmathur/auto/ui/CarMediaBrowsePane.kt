package com.vayunmathur.auto.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.domain.CarUiFormatters
import com.vayunmathur.auto.platform.CarAppKind
import com.vayunmathur.auto.platform.CarMediaBrowserState
import com.vayunmathur.auto.platform.CarMediaItem
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconAlbum
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconLibraryMusic
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/** Actions emitted by [CarMediaBrowsePane]. */
@Immutable
data class CarMediaBrowseCallbacks(
    val onSwitchToNowPlaying: () -> Unit,
    val onSelectTab: (String) -> Unit,
    val onBrowseInto: (CarMediaItem) -> Unit,
    val onNavigateUp: () -> Unit,
    val onPlayItem: (CarMediaItem) -> Unit,
    val onPlayPause: () -> Unit = {},
)

/**
 * Coolwalk library browser pane inside [CarMediaAppScreen]:
 * pill tabs (icon + label + selected tonal pill) or breadcrumb back header,
 * grouped album-art grid cards & spacious tracklist rows, and a persistent
 * bottom [CarMediaMiniDock] whenever media is active.
 */
@Composable
fun CarMediaBrowsePane(
    state: CarMediaBrowserState,
    callbacks: CarMediaBrowseCallbacks,
    modifier: Modifier = Modifier,
    nowPlaying: NowPlayingInfo? = null,
) {
    val palette = CoolwalkDarkPalette
    val currentFolder = state.breadcrumbs.lastOrNull()
    val backLabel = stringResource(R.string.car_media_back)
    val activeNowPlaying = nowPlaying?.takeIf { it.shouldShowCard() }

    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (currentFolder != null) {
                Surface(
                    onClick = callbacks.onNavigateUp,
                    shape = CircleShape,
                    color = palette.cardSurfaceElevated,
                    modifier =
                        Modifier.size(52.dp).semantics {
                            contentDescription = backLabel
                            role = Role.Button
                        },
                ) {
                    Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                        IconBack(modifier = Modifier.size(28.dp), tint = palette.primaryText)
                    }
                }
                Text(
                    text = currentFolder.title,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
            } else {
                CarAppIcon(
                    icon = state.appIcon,
                    label = state.appLabel,
                    contentDescription = null,
                    size = 44.dp,
                    fallbackKind = CarAppKind.MEDIA_BROWSER,
                )
                if (state.tabs.isNotEmpty()) {
                    MediaRootTabStrip(
                        tabs = state.tabs,
                        activeTabId = state.activeTabId,
                        onSelectTab = callbacks.onSelectTab,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Text(
                        text = state.appLabel.ifBlank { stringResource(R.string.car_media_browse) },
                        fontSize = 25.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                }
            }
            FilledTonalButton(onClick = callbacks.onSwitchToNowPlaying) {
                Text(
                    text = stringResource(R.string.car_media_now_playing),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        MediaBrowseBody(
            state = state,
            onBrowseInto = callbacks.onBrowseInto,
            onPlayItem = callbacks.onPlayItem,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        if (activeNowPlaying != null) {
            CarMediaMiniDock(
                nowPlaying = activeNowPlaying,
                onExpand = callbacks.onSwitchToNowPlaying,
                onPlayPause = callbacks.onPlayPause,
            )
        }
    }
}

@Composable
private fun MediaRootTabStrip(
    tabs: List<CarMediaItem>,
    activeTabId: String?,
    onSelectTab: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (tab in tabs) {
            val selected = tab.mediaId == activeTabId
            val fg = if (selected) palette.accent else palette.primaryText.copy(alpha = 0.72f)
            Surface(
                onClick = { onSelectTab(tab.mediaId) },
                shape = RoundedCornerShape(percent = 50),
                color = if (selected) palette.accent.copy(alpha = 0.2f) else Color.Transparent,
                border = if (selected) BorderStroke(1.dp, palette.accent.copy(alpha = 0.55f)) else null,
                modifier = Modifier.heightIn(min = 50.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    MediaTabCategoryIcon(title = tab.title, tint = fg)
                    Text(
                        text = tab.title,
                        fontSize = 18.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) Color.White else fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaTabCategoryIcon(
    title: String,
    tint: Color,
) {
    val lower = title.lowercase()
    val mod = Modifier.size(20.dp)
    when {
        lower.contains("home") || lower.contains("for you") -> IconHome(modifier = mod, tint = tint)
        lower.contains("library") || lower.contains("collection") -> IconLibraryMusic(modifier = mod, tint = tint)
        lower.contains("album") || lower.contains("explore") -> IconAlbum(modifier = mod, tint = tint)
        else -> IconMusicNote(modifier = mod, tint = tint)
    }
}

@Composable
private fun MediaBrowseBody(
    state: CarMediaBrowserState,
    onBrowseInto: (CarMediaItem) -> Unit,
    onPlayItem: (CarMediaItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    when {
        state.loading ->
            Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
                Text(text = stringResource(R.string.car_media_loading), fontSize = 20.sp, color = palette.secondaryText)
            }
        !state.errorMessage.isNullOrBlank() ->
            Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
                Text(text = state.errorMessage, fontSize = 20.sp, color = palette.secondaryText)
            }
        state.items.isEmpty() ->
            Column(
                modifier = modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                IconMusicNote(modifier = Modifier.size(44.dp), tint = palette.secondaryText)
                Text(text = stringResource(R.string.car_media_empty), fontSize = 20.sp, color = palette.secondaryText)
            }
        else -> {
            val sections =
                remember(state.items) {
                    CarUiFormatters.groupMediaBrowseItems(
                        items = state.items,
                        groupTitleOf = { it.groupTitle },
                        preferGridOf = { it.preferGrid },
                        hasArtworkOf = { it.artworkData != null || !it.artworkUri.isNullOrBlank() },
                        browsableOf = { it.browsable },
                    )
                }
            BoxWithConstraints(modifier) {
                val columns = if (maxWidth >= WIDE_MEDIA_GRID_BREAKPOINT) 4 else 3
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    sections.forEachIndexed { sectionIndex, section ->
                        section.title?.let { headerTitle ->
                            item(key = "header-$sectionIndex-$headerTitle") {
                                Text(
                                    text = headerTitle,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 10.dp)
                                            .semantics { heading() },
                                )
                            }
                        }
                        if (section.useGrid) {
                            val chunks = section.items.chunked(columns)
                            itemsIndexed(chunks, key = { rowIdx, _ -> "grid-$sectionIndex-$rowIdx" }) { _, rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    for (item in rowItems) {
                                        CarMediaBrowseGridCard(
                                            item = item,
                                            onClick = { if (item.browsable) onBrowseInto(item) else onPlayItem(item) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    repeat(columns - rowItems.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        } else {
                            itemsIndexed(
                                section.items,
                                key = { itemIdx, item -> "row-$sectionIndex-$itemIdx-${item.mediaId}" },
                            ) { index, item ->
                                CarMediaBrowseRow(
                                    item = item,
                                    showDivider = index < section.items.lastIndex,
                                    onClick = { if (item.browsable) onBrowseInto(item) else onPlayItem(item) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val WIDE_MEDIA_GRID_BREAKPOINT = 760.dp
