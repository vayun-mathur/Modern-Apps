package com.vayunmathur.keyboard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.keyboard.R
import com.vayunmathur.keyboard.data.ClipItem
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconPaste
import com.vayunmathur.library.ui.MaterialTheme

/** Longest side, in pixels, that a cached clipboard image is decoded down to for previews. */
internal const val THUMBNAIL_PX = 256

/**
 * The chip that appears in the strip right after a copy: tap the icon to open the full
 * clipboard, tap the body to paste, tap the X to throw the clip away.
 *
 * It takes over the strip slot rather than adding a permanent row — suggestions and a
 * fresh clip never want the space at the same moment, because the clip is offered before
 * the user has typed anything and goes away as soon as they do.
 */
@Composable
fun ClipboardStrip(
    height: Dp,
    item: ClipItem,
    onOpen: () -> Unit,
    onPaste: () -> Unit,
    onDelete: () -> Unit,
    initialRevealed: Boolean = false,
) {
    val tick = rememberKeyHapticTick()
    val openLabel = stringResource(R.string.open_clipboard)
    val pasteLabel = stringResource(R.string.paste_clip)
    val deleteLabel = stringResource(R.string.delete_clip)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(height)
                .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxHeight()
                    .defaultMinSize(minWidth = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .semantics { contentDescription = openLabel }
                    .clickable(role = Role.Button) {
                        tick()
                        onOpen()
                    }.padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            IconPaste(
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(role = Role.Button, onClickLabel = pasteLabel) {
                        tick()
                        onPaste()
                    }.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClipPreview(item, Modifier.weight(1f), fontSize = 14.sp, initialRevealed = initialRevealed)
        }
        Box(
            modifier =
                Modifier
                    .fillMaxHeight()
                    .defaultMinSize(minWidth = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .semantics { contentDescription = deleteLabel }
                    .clickable(role = Role.Button) {
                        tick()
                        onDelete()
                    }.padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            IconClose(
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
