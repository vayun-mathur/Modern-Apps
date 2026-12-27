package com.vayunmathur.books.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.domain.BookItem
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.IconMenuBook
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import kotlin.math.abs

private val COVER_PALETTES =
    listOf(
        Color(0xFF1F3B4D) to Color(0xFF335C67),
        Color(0xFF4A2545) to Color(0xFF7A3E65),
        Color(0xFF2D4739) to Color(0xFF4C725D),
        Color(0xFF5C3A21) to Color(0xFF8E5A35),
        Color(0xFF2E3A59) to Color(0xFF4B5E8B),
        Color(0xFF4E342E) to Color(0xFF795548),
    )

/** Renders a book's local cover artwork or a deterministic typographic cover fallback with format badge. */
@Composable
fun BookCoverArt(
    book: BookItem,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val imageBitmap =
        remember(book.coverPath) {
            val path = book.coverPath
            if (path.isNullOrBlank()) null else BitmapFactory.decodeFile(path)?.asImageBitmap()
        }
    val (startColor, endColor) =
        remember(book.title) {
            val index = abs(book.title.hashCode()) % COVER_PALETTES.size
            COVER_PALETTES[index]
        }
    val formatLabel =
        stringResource(
            if (book.format == BookFormat.EPUB) R.string.format_epub else R.string.format_cbz,
        )

    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(startColor, endColor))),
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = book.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(if (compact) 6.dp else 12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(modifier = Modifier.padding(top = 2.dp)) {
                    if (book.format == BookFormat.EPUB) {
                        IconMenuBook(tint = Color.White.copy(alpha = 0.85f))
                    } else {
                        IconImage(tint = Color.White.copy(alpha = 0.85f))
                    }
                }
                if (!compact) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = book.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (book.author.isNotBlank()) {
                            Text(
                                text = book.author,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(6.dp),
            color = Color.Black.copy(alpha = 0.65f),
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp),
        ) {
            Text(
                text = formatLabel,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}
