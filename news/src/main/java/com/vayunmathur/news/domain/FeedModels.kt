package com.vayunmathur.news.domain

import kotlinx.serialization.Serializable

/** Whether [url] uses an HTTP or HTTPS scheme. */
internal fun isHttpUrl(url: String): Boolean =
    url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

/**
 * Whether [url] is strictly safe to launch in an external browser via `ACTION_VIEW`:
 * `http://` or `https://` scheme, non-blank host, and no whitespace or ASCII control chars.
 */
fun isValidBrowserUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.any { it.code <= 0x20 || it.code == 0x7F }) return false
    val afterScheme =
        when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed.substring(7)
            else -> return false
        }
    val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
    if (authority.isEmpty()) return false
    val hostPort = authority.substringAfterLast('@')
    val host =
        if (hostPort.startsWith('[')) {
            val end = hostPort.indexOf(']')
            if (end <= 1) return false
            hostPort.substring(0, end + 1)
        } else {
            hostPort.substringBefore(':')
        }
    return host.isNotEmpty() && !host.startsWith('.') && !host.endsWith('.')
}

/** One article stub from the static server feed, before its body is fetched. */
data class FeedArticle(
    val url: String,
    val sourceId: String,
    val title: String,
    val publishedAtMillis: Long,
    val imageUrl: String? = null,
    val keywords: List<String> = emptyList(),
    /** Server-feed only: source meters this article. Not persisted (catalog badges cover it). */
    val metered: Boolean = false,
    /** BCP-47 language (server `language`, or the source catalog default). Persisted (Room v5). */
    val language: String? = null,
    /**
     * Server story assignment (`story_id` in the static feed): same value for
     * every article the server grouped into one story. This is the
     * *only* grouping key — the client makes no grouping decisions
     * (see [StoryGrouping]). Null/blank means the article is its own
     * singleton story. Persisted in Room (CachedArticle.storyId) so
     * it survives caching.
     */
    val serverStoryId: String? = null,
    /**
     * Server-generated one-line story summary (`story_one_liner`).
     * The ONLY server-generated text the client may display (labelled
     * as a summary). Extracted article text is never served or shown;
     * the reader still fetches bodies on-device. Persisted like
     * [serverStoryId].
     */
    val storyOneLiner: String? = null,
    /** Server canonical story headline (`story_title`), if it differs. */
    val serverStoryTitle: String? = null,
    /**
     * Independent tellings in this article's story (`story_independent`):
     * verbatim copies of one telling count once, so ranking by this
     * does not reward wire copy-paste. Null when the server did not
     * supply it (ranking falls back to the raw source count).
     */
    val storyIndependentSources: Int? = null,
    /**
     * Server headline-classified topics (`topics` in news.json:
     * `science` / `technology`). Lets a generalist source's science
     * or tech story file under Science/Technology, which source-tag
     * inheritance alone starves (21 Science sources in the catalog).
     * Persisted in Room (CachedArticle.topics).
     */
    val topics: List<String> = emptyList(),
)

/** One block of an extracted article body, in reading order. */
@Serializable
sealed interface ArticleBlock {
    /** Plain body prose paragraph. */
    @Serializable
    data class Paragraph(
        val text: String,
    ) : ArticleBlock

    /** Section heading within the article body. */
    @Serializable
    data class Heading(
        val text: String,
    ) : ArticleBlock

    /** Inline article image with optional alt-text [caption]. */
    @Serializable
    data class Image(
        val url: String,
        val caption: String? = null,
    ) : ArticleBlock
}

/** The clean, extracted article the reader renders. */
@Serializable
data class ExtractedArticle(
    val url: String,
    val title: String,
    val byline: String? = null,
    val publishedAtMillis: Long? = null,
    val heroImageUrl: String? = null,
    val blocks: List<ArticleBlock> = emptyList(),
) {
    /** Plain-text body length; used to judge extraction quality / truncation. */
    val bodyChars: Int get() =
        blocks.sumOf {
            when (it) {
                is ArticleBlock.Paragraph -> it.text.length
                is ArticleBlock.Heading -> it.text.length
                is ArticleBlock.Image -> 0
            }
        }
}
