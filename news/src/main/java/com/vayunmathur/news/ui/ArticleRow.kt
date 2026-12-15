package com.vayunmathur.news.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.format.formatRelativeAge
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.IconBookmark
import com.vayunmathur.library.ui.IconBookmarkBorder
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.news.R
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.domain.SourceCatalog

/** One feed row: source, relative time, title and thumbnail when the feed carried one. */
@Composable
fun ArticleRow(
    article: CachedArticle,
    onClick: () -> Unit,
    onToggleBookmark: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onClick)
                .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            val sourceName = SourceCatalog.byId(article.sourceId)?.name ?: article.sourceId
            val whenText = relativeTime(article.publishedAtMillis)
            Row {
                Text(
                    text = sourceName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (whenText.isNotEmpty()) {
                    Text(
                        text = " · ",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                    Text(
                        text = whenText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
            }
            Text(
                article.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (article.imageUrl != null) {
            AsyncImage(
                model = article.imageUrl,
                contentDescription = null,
                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
            )
        }
        val bookmarkDescription =
            stringResource(
                if (article.bookmarked) R.string.bookmark_remove else R.string.bookmark_save,
            )
        IconButton(
            onClick = onToggleBookmark,
            modifier = Modifier.semantics { contentDescription = bookmarkDescription },
        ) {
            Box(modifier = Modifier.clearAndSetSemantics {}) {
                if (article.bookmarked) {
                    IconBookmark()
                } else {
                    IconBookmarkBorder()
                }
            }
        }
    }
}

/** Optional fixed clock for deterministic Compose screenshot fixtures; null uses live system time. */
internal val LocalRelativeNowMillis = staticCompositionLocalOf<Long?> { null }

@Composable
internal fun relativeTime(millis: Long): String =
    formatRelativeAge(
        millis,
        LocalRelativeNowMillis.current ?: System.currentTimeMillis(),
        justNowLabel = stringResource(R.string.time_just_now),
    )
