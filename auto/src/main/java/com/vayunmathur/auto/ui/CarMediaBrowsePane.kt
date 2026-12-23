package com.vayunmathur.auto.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import com.vayunmathur.auto.platform.CarAppKind
import com.vayunmathur.auto.platform.CarMediaBrowserState
import com.vayunmathur.auto.platform.CarMediaItem
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Actions emitted by [CarMediaBrowsePane]. */
@Immutable
data class CarMediaBrowseCallbacks(
    val onSwitchToNowPlaying: () -> Unit,
    val onSelectTab: (String) -> Unit,
    val onBrowseInto: (CarMediaItem) -> Unit,
    val onNavigateUp: () -> Unit,
    val onPlayItem: (CarMediaItem) -> Unit,
)

/**
 * Library browser pane inside [CarMediaAppScreen]: flat Coolwalk `#242627` header
 * with root tabs or folder breadcrumb back arrow, "Now playing" pill, and flat
 * browsable/playable rows separated by `1dp` `#3C4043` hairline dividers.
 */
@Composable
fun CarMediaBrowsePane(
    state: CarMediaBrowserState,
    callbacks: CarMediaBrowseCallbacks,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    val currentFolder = state.breadcrumbs.lastOrNull()
    val backLabel = stringResource(R.string.car_media_back)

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
                    color = Color.Transparent,
                    modifier =
                        Modifier
                            .size(52.dp)
                            .semantics {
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
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Normal,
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
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Normal,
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
            Surface(
                onClick = { onSelectTab(tab.mediaId) },
                shape = RoundedCornerShape(percent = 50),
                color = if (selected) Color(0xFF3C484B) else Color.Transparent,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = tab.title,
                        fontSize = 18.sp,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        color = if (selected) palette.primaryText else palette.primaryText.copy(alpha = 0.56f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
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
        else ->
            LazyColumn(
                modifier = modifier,
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(state.items, key = { _, item -> item.mediaId }) { index, item ->
                    MediaBrowseRow(
                        item = item,
                        showDivider = index < state.items.lastIndex,
                        onClick = { if (item.browsable) onBrowseInto(item) else onPlayItem(item) },
                    )
                }
            }
    }
}

@Composable
private fun MediaBrowseRow(
    item: CarMediaItem,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    val palette = CoolwalkDarkPalette
    val artwork = rememberBrowseArtwork(item.artworkData)
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 76.dp)
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.cardSurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                if (artwork != null) {
                    Image(
                        bitmap = artwork,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (item.browsable) {
                    IconFolder(modifier = Modifier.size(26.dp), tint = palette.primaryText)
                } else {
                    IconMusicNote(modifier = Modifier.size(26.dp), tint = palette.primaryText)
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Normal,
                    color = palette.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                item.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                    Text(
                        text = sub,
                        fontSize = 18.sp,
                        color = palette.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.browsable) {
                IconChevronRight(modifier = Modifier.size(28.dp), tint = palette.primaryText)
            } else {
                IconPlay(modifier = Modifier.size(26.dp), tint = palette.accent)
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 24.dp),
                thickness = 1.dp,
                color = palette.divider,
            )
        }
    }
}

@Composable
private fun rememberBrowseArtwork(bytes: ByteArray?): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, bytes) {
        if (bytes == null || bytes.isEmpty()) {
            value = null
            return@produceState
        }
        value =
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            }
    }
    return bitmap
}
