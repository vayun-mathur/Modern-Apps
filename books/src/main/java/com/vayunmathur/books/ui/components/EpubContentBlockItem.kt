package com.vayunmathur.books.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.ContentBlock
import com.vayunmathur.books.domain.HighlightItem
import com.vayunmathur.books.domain.ReaderSettings
import com.vayunmathur.books.domain.StyledRun
import com.vayunmathur.books.ui.ReaderPalette
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/** Typography and color configuration shared across all EPUB content block renderers. */
data class BlockRenderStyle(
    val settings: ReaderSettings,
    val palette: ReaderPalette,
    val fontFamily: FontFamily,
)

/** Renders a single reflowable EPUB [ContentBlock] with typography, highlight tint, and embedded images. */
@Composable
fun EpubContentBlockItem(
    block: ContentBlock,
    style: BlockRenderStyle,
    highlight: HighlightItem?,
    onHighlightClick: (String) -> Unit,
    loadImage: suspend (String) -> Bitmap?,
) {
    when (block) {
        is ContentBlock.Heading -> HeadingBlock(block, style, highlight, onHighlightClick)
        is ContentBlock.Paragraph -> TextBlock(block.runs, style, highlight, onHighlightClick)
        is ContentBlock.Blockquote -> BlockquoteBlock(block, style, highlight, onHighlightClick)
        is ContentBlock.ListItem -> ListItemBlock(block, style, highlight, onHighlightClick)
        is ContentBlock.Image -> EmbeddedImageBlock(block, style.palette, loadImage)
        ContentBlock.Divider ->
            HorizontalDivider(
                color = style.palette.blockquoteBorder,
                modifier = Modifier.padding(vertical = 12.dp),
            )
    }
}

@Composable
private fun HeadingBlock(
    block: ContentBlock.Heading,
    style: BlockRenderStyle,
    highlight: HighlightItem?,
    onHighlightClick: (String) -> Unit,
) {
    val scale =
        when (block.level) {
            1 -> 1.45f
            2 -> 1.3f
            3 -> 1.18f
            else -> 1.08f
        }
    val sizeSp = (style.settings.fontSizeSp * scale).sp
    val highlightBg = highlight?.let { Color(it.color.argb) } ?: Color.Transparent
    Text(
        text = buildStyledAnnotatedString(block.runs),
        color = style.palette.onBackground,
        fontSize = sizeSp,
        lineHeight = sizeSp * 1.25f,
        fontWeight = FontWeight.Bold,
        fontFamily = style.fontFamily,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(highlightBg)
                .clickable { onHighlightClick(block.plainText()) }
                .padding(top = 14.dp, bottom = 6.dp, start = 4.dp, end = 4.dp),
    )
}

@Composable
private fun TextBlock(
    runs: List<StyledRun>,
    style: BlockRenderStyle,
    highlight: HighlightItem?,
    onHighlightClick: (String) -> Unit,
) {
    val fontSize = style.settings.fontSizeSp.sp
    val plain = remember(runs) { runs.joinToString("") { it.text } }
    val highlightBg = highlight?.let { Color(it.color.argb) } ?: Color.Transparent
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(highlightBg)
                .clickable { onHighlightClick(plain) }
                .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = buildStyledAnnotatedString(runs),
            color = style.palette.onBackground,
            fontSize = fontSize,
            lineHeight = fontSize * style.settings.lineHeightMultiplier,
            fontFamily = style.fontFamily,
        )
        if (highlight != null && highlight.note.isNotBlank()) {
            HighlightNoteChip(note = highlight.note, palette = style.palette)
        }
    }
}

@Composable
private fun BlockquoteBlock(
    block: ContentBlock.Blockquote,
    style: BlockRenderStyle,
    highlight: HighlightItem?,
    onHighlightClick: (String) -> Unit,
) {
    val fontSize = (style.settings.fontSizeSp * 0.95f).sp
    val highlightBg = highlight?.let { Color(it.color.argb) } ?: Color.Transparent
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(if (highlightBg != Color.Transparent) highlightBg else style.palette.surface)
                .clickable { onHighlightClick(block.plainText()) }
                .padding(vertical = 8.dp, horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .width(3.dp)
                    .heightIn(min = 24.dp)
                    .background(style.palette.blockquoteBorder, RoundedCornerShape(2.dp)),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = buildStyledAnnotatedString(block.runs),
                color = style.palette.secondaryText,
                fontSize = fontSize,
                lineHeight = fontSize * style.settings.lineHeightMultiplier,
                fontStyle = FontStyle.Italic,
                fontFamily = style.fontFamily,
            )
            if (highlight != null && highlight.note.isNotBlank()) {
                HighlightNoteChip(note = highlight.note, palette = style.palette)
            }
        }
    }
}

@Composable
private fun ListItemBlock(
    block: ContentBlock.ListItem,
    style: BlockRenderStyle,
    highlight: HighlightItem?,
    onHighlightClick: (String) -> Unit,
) {
    val marker = if (block.ordered) "${block.index}." else "\u2022"
    val fontSize = style.settings.fontSizeSp.sp
    val highlightBg = highlight?.let { Color(it.color.argb) } ?: Color.Transparent
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(highlightBg)
                .clickable { onHighlightClick(block.plainText()) }
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = marker,
            color = style.palette.secondaryText,
            fontSize = fontSize,
            lineHeight = fontSize * style.settings.lineHeightMultiplier,
            fontFamily = style.fontFamily,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = buildStyledAnnotatedString(block.runs),
                color = style.palette.onBackground,
                fontSize = fontSize,
                lineHeight = fontSize * style.settings.lineHeightMultiplier,
                fontFamily = style.fontFamily,
            )
            if (highlight != null && highlight.note.isNotBlank()) {
                HighlightNoteChip(note = highlight.note, palette = style.palette)
            }
        }
    }
}

@Composable
private fun EmbeddedImageBlock(
    block: ContentBlock.Image,
    palette: ReaderPalette,
    loadImage: suspend (String) -> Bitmap?,
) {
    var bitmap by remember(block.resolvedPath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(block.resolvedPath) {
        bitmap = loadImage(block.resolvedPath)
    }
    val decoded = bitmap
    if (decoded != null) {
        Image(
            bitmap = decoded.asImageBitmap(),
            contentDescription = block.altText.ifBlank { null },
            contentScale = ContentScale.FillWidth,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
                    .clip(RoundedCornerShape(8.dp)),
        )
    } else if (block.altText.isNotBlank()) {
        Text(
            text = block.altText,
            style = MaterialTheme.typography.bodySmall,
            color = palette.secondaryText,
            modifier = Modifier.padding(vertical = 6.dp),
        )
    }
}

@Composable
private fun HighlightNoteChip(
    note: String,
    palette: ReaderPalette,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = palette.surface,
    ) {
        Text(
            text = stringResource(R.string.highlight_note_badge, note),
            style = MaterialTheme.typography.labelSmall,
            color = palette.secondaryText,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private fun buildStyledAnnotatedString(runs: List<StyledRun>): AnnotatedString =
    buildAnnotatedString {
        for (run in runs) {
            val style =
                SpanStyle(
                    fontWeight = if (run.bold) FontWeight.Bold else null,
                    fontStyle = if (run.italic) FontStyle.Italic else null,
                    fontFamily = if (run.monospace) FontFamily.Monospace else null,
                )
            withStyle(style) { append(run.text) }
        }
    }
