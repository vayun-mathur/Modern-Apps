package com.vayunmathur.auto.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CarMediaItem
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.Text

/**
 * Spacious `72dp` Coolwalk track/folder row inside [CarMediaBrowsePane]:
 * `52dp` rounded artwork (loaded from bytes or local `ContentResolver` URI),
 * explicit `E` badge, downloaded badge, subtitle, and trailing chevron or play cue.
 */
@Composable
fun CarMediaBrowseRow(
    item: CarMediaItem,
    showDivider: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp)
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CarArtworkImage(
                artworkData = item.artworkData,
                artworkUri = item.artworkUri,
                shape = RoundedCornerShape(12.dp),
                browsable = item.browsable,
                maxDimensionPx = 160,
                placeholderIconSize = 26.dp,
                modifier = Modifier.size(52.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.title,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.isExplicit) CarExplicitBadge()
                    if (item.isDownloaded) {
                        val downloadedLabel = stringResource(R.string.car_media_downloaded)
                        IconDownload(
                            modifier =
                                Modifier
                                    .size(18.dp)
                                    .clearAndSetSemantics { contentDescription = downloadedLabel },
                            tint = palette.accent,
                        )
                    }
                }
                item.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                    Text(
                        text = sub,
                        fontSize = 17.sp,
                        color = palette.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.browsable) {
                IconChevronRight(modifier = Modifier.size(28.dp), tint = palette.secondaryText)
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
