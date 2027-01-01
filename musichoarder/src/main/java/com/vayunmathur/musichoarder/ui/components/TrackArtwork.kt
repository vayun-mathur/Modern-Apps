package com.vayunmathur.musichoarder.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.IconAlbum
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.MaterialTheme

/** Rounded square cover artwork thumbnail with themed fallback glyph. */
@Composable
fun TrackArtwork(
    url: String?,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    cornerRadius: Dp = 10.dp,
    isAlbum: Boolean = false,
    isArtist: Boolean = false,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier =
            modifier
                .size(size)
                .clip(shape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        val tint = MaterialTheme.colorScheme.onSecondaryContainer
        when {
            isArtist -> IconPerson(tint = tint)
            isAlbum -> IconAlbum(tint = tint)
            else -> IconMusicNote(tint = tint)
        }
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
