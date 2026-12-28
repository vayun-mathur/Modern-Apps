package com.vayunmathur.auto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CarMediaQueueItem
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Driving-safe Up Next queue panel inside [CarMediaNowPlayingPane]:
 * displays upcoming queue tracks with clear active-track highlighting and
 * 1-tap jump to any queued index.
 */
@Composable
fun CarMediaQueuePanel(
    queue: List<CarMediaQueueItem>,
    accentColor: Color,
    onAccentColor: Color,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    Surface(
        modifier = modifier.fillMaxSize(),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xCC1E2022),
    ) {
        Column(Modifier.fillMaxSize()) {
            Text(
                text = stringResource(R.string.car_media_up_next),
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                        .semantics { heading() },
            )
            HorizontalDivider(thickness = 1.dp, color = palette.divider)
            if (queue.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.car_media_queue_empty),
                        fontSize = 19.sp,
                        color = palette.secondaryText,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 6.dp),
                ) {
                    itemsIndexed(queue, key = { idx, item -> "${item.mediaId}#$idx" }) { idx, item ->
                        QueueRow(
                            item = item,
                            accentColor = accentColor,
                            onAccentColor = onAccentColor,
                            showDivider = idx < queue.lastIndex,
                            onClick = { onSelectIndex(item.index) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueRow(
    item: CarMediaQueueItem,
    accentColor: Color,
    onAccentColor: Color,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    val palette = CoolwalkDarkPalette
    val rowBg = if (item.active) accentColor.copy(alpha = 0.16f) else Color.Transparent
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 66.dp)
                    .background(rowBg)
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (item.active) accentColor else palette.cardSurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                if (item.active) {
                    IconMusicNote(modifier = Modifier.size(22.dp), tint = onAccentColor)
                } else {
                    Text(
                        text = (item.index + 1).toString(),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.secondaryText,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    fontSize = 20.sp,
                    fontWeight = if (item.active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (item.active) accentColor else Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                item.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                    Text(
                        text = sub,
                        fontSize = 16.sp,
                        color = palette.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!item.active) {
                IconPlay(modifier = Modifier.size(22.dp), tint = palette.secondaryText)
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp),
                thickness = 1.dp,
                color = palette.divider.copy(alpha = 0.6f),
            )
        }
    }
}
