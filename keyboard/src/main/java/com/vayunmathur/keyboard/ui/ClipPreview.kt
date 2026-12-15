package com.vayunmathur.keyboard.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.keyboard.R
import com.vayunmathur.keyboard.data.ClipItem
import com.vayunmathur.keyboard.data.ClipboardStore
import com.vayunmathur.library.ui.IconVisibilityOff
import com.vayunmathur.library.ui.IconVisible
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A clip rendered as one line of text or a thumbnail. Sensitive text is blurred until the
 * eye is tapped; the reveal is local to this composable and resets whenever it leaves the
 * screen, so nothing stays unblurred behind the user's back.
 */
@Composable
fun ClipPreview(
    item: ClipItem,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 14.sp,
    initialRevealed: Boolean = false,
) {
    var revealed by remember(item.id, initialRevealed) { mutableStateOf(initialRevealed) }
    val thumbnail = rememberClipThumbnail(item)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        val hidden = item.sensitive && !revealed
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            when {
                thumbnail != null ->
                    Image(
                        bitmap = thumbnail,
                        contentDescription = stringResource(R.string.image),
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.CenterStart,
                        modifier =
                            Modifier
                                .fillMaxHeight()
                                .then(if (hidden) Modifier.blur(10.dp) else Modifier),
                    )
                item.isImage ->
                    Text(
                        text = stringResource(R.string.image),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = fontSize,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                else ->
                    Text(
                        text = item.preview,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = fontSize,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // RenderEffect-backed blur (API 31+) plus password semantics so
                        // TalkBack does not speak hidden sensitive clips aloud.
                        modifier =
                            if (hidden) {
                                Modifier
                                    .blur(8.dp)
                                    .semantics { password() }
                            } else {
                                Modifier
                            },
                    )
            }
        }
        if (item.sensitive) {
            val toggleDescription =
                stringResource(if (revealed) R.string.hide_sensitive_clip else R.string.show_sensitive_clip)
            Box(
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .defaultMinSize(minWidth = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .semantics { contentDescription = toggleDescription }
                        .clickable(role = Role.Button) { revealed = !revealed }
                        .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                val tint = MaterialTheme.colorScheme.onSurfaceVariant
                if (revealed) {
                    IconVisibilityOff(modifier = Modifier.size(18.dp), tint = tint)
                } else {
                    IconVisible(modifier = Modifier.size(18.dp), tint = tint)
                }
            }
        }
    }
}

/** Decode an image clip's thumbnail off the main thread, once per clip. */
@Composable
private fun rememberClipThumbnail(item: ClipItem): ImageBitmap? {
    val file = item.imageFile ?: return null
    return produceState<ImageBitmap?>(initialValue = null, key1 = item.id) {
        value =
            withContext(Dispatchers.IO) {
                ClipboardStore.decodeThumbnail(file, THUMBNAIL_PX)?.asImageBitmap()
            }
    }.value
}
