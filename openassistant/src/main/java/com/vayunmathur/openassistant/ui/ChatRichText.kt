package com.vayunmathur.openassistant.ui

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.core.net.toUri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.parseMarkdown
import com.vayunmathur.openassistant.domain.ChatMarkdownLinks

/**
 * Renders assistant Markdown text with clickable, scheme-validated web links.
 *
 * Extracts `[[1]](https://...)` citations and standard `[label](https://...)` links before
 * [parseMarkdown] runs so brackets stay visible, hidden URL characters never leak into
 * accessibility text, and every tap routes through [onOpenUrl] instead of Compose's
 * unvalidated default URI handler.
 */
internal fun buildRichChatText(
    text: String,
    linkColor: Color,
    citationBackground: Color = Color.Unspecified,
    onOpenUrl: (String) -> Unit,
): AnnotatedString {
    val extracted = ChatMarkdownLinks.extract(text)
    val parsed = parseMarkdown(extracted.placeholderText, showMarkers = false)
    if (extracted.links.isEmpty()) return parsed

    val raw = parsed.text
    val placements = findPlaceholders(raw, extracted.links.size)
    if (placements.isEmpty()) return parsed

    val offsetMap = IntArray(raw.length + 1)
    val linkRanges = ArrayList<Triple<Int, Int, Int>>(placements.size)
    val rebuiltText =
        buildString(raw.length) {
            var cursor = 0
            for (placement in placements) {
                while (cursor < placement.start) {
                    offsetMap[cursor] = length
                    append(raw[cursor])
                    cursor++
                }
                val newStart = length
                for (j in placement.start until placement.end) {
                    offsetMap[j] = newStart
                }
                append(extracted.links[placement.linkIndex].label)
                val newEnd = length
                linkRanges += Triple(placement.linkIndex, newStart, newEnd)
                cursor = placement.end
            }
            while (cursor < raw.length) {
                offsetMap[cursor] = length
                append(raw[cursor])
                cursor++
            }
            offsetMap[raw.length] = length
        }

    return buildAnnotatedString {
        append(rebuiltText)
        for (paragraph in parsed.paragraphStyles) {
            val start = offsetMap[paragraph.start.coerceIn(0, raw.length)]
            val end = offsetMap[paragraph.end.coerceIn(0, raw.length)]
            if (start < end) addStyle(paragraph.item, start, end)
        }
        for (span in parsed.spanStyles) {
            val start = offsetMap[span.start.coerceIn(0, raw.length)]
            val end = offsetMap[span.end.coerceIn(0, raw.length)]
            if (start < end) addStyle(span.item, start, end)
        }
        for ((linkIndex, start, end) in linkRanges) {
            val link = extracted.links[linkIndex]
            val style =
                if (link.isCitation) {
                    SpanStyle(
                        color = linkColor,
                        fontWeight = FontWeight.Bold,
                        background = citationBackground,
                    )
                } else {
                    SpanStyle(
                        color = linkColor,
                        fontWeight = FontWeight.Bold,
                        textDecoration = TextDecoration.Underline,
                    )
                }
            addStyle(style, start, end)
            addLink(
                LinkAnnotation.Clickable(
                    tag = "chat_link_$linkIndex",
                    styles = TextLinkStyles(style = style),
                    linkInteractionListener = { onOpenUrl(link.url) },
                ),
                start,
                end,
            )
        }
    }
}

/** Validates an `http`/`https` URL and launches it externally, reporting errors via [ExternalIntents]. */
internal fun openWebLink(
    context: Context,
    url: String,
    openLinkFailedText: String,
) {
    val trimmed = url.trim()
    if (!ChatMarkdownLinks.isAllowedWebUrl(trimmed)) {
        Log.status("LiteRTChatUi", "Refused non-web link: $trimmed")
        return
    }
    val uri = runCatching { trimmed.toUri() }.getOrNull() ?: return
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") {
        Log.status("LiteRTChatUi", "Refused non-web link scheme '$scheme'")
        return
    }
    val intent =
        Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    if (!ExternalIntents.launch(context, intent, failureMessage = openLinkFailedText)) {
        Log.status("LiteRTChatUi", "No app available to open link: $trimmed")
    }
}

private data class PlaceholderMatch(
    val start: Int,
    val end: Int,
    val linkIndex: Int,
)

private fun findPlaceholders(
    raw: String,
    linkCount: Int,
): List<PlaceholderMatch> {
    val matches = mutableListOf<PlaceholderMatch>()
    var i = 0
    while (i < raw.length) {
        if (raw[i] == ChatMarkdownLinks.PLACEHOLDER_START) {
            val end = raw.indexOf(ChatMarkdownLinks.PLACEHOLDER_END, i + 1)
            if (end > i + 1) {
                val idx = raw.substring(i + 1, end).toIntOrNull()
                if (idx != null && idx in 0 until linkCount) {
                    matches += PlaceholderMatch(i, end + 1, idx)
                    i = end + 1
                    continue
                }
            }
        }
        i++
    }
    return matches
}
