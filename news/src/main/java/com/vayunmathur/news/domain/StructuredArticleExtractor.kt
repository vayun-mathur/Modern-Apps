package com.vayunmathur.news.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Pure structured-data article extractor: parses JSON-LD (`NewsArticle`,
 * `Article`, `BlogPosting`, `LiveBlogPosting`, `@graph`, nested arrays,
 * `mainEntity`) and SSR hydration payloads (Arc `Fusion.globalContent`,
 * Next.js `__NEXT_DATA__`). Never throws on malformed JSON.
 */
internal object StructuredArticleExtractor {
    private val lenientJson =
        Json {
            isLenient = true
            ignoreUnknownKeys = true
        }

    private val ARTICLE_SCHEMA_TYPES =
        setOf(
            "newsarticle",
            "article",
            "reportagenewsarticle",
            "analysisnewsarticle",
            "opinionnewsarticle",
            "reviewnewsarticle",
            "backgroundnewsarticle",
            "blogposting",
            "liveblogposting",
            "scholarlyarticle",
            "techarticle",
        )

    private val JSON_LD_SCRIPT_REGEX =
        Regex(
            """<script\b[^>]*type\s*=\s*["']application/ld\+json["'][^>]*>(.*?)</script>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )

    private val NEXT_DATA_SCRIPT_REGEX =
        Regex(
            """<script\b[^>]*id\s*=\s*["']__NEXT_DATA__["'][^>]*>(.*?)</script>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )

    private val FUSION_MARKER_REGEX = Regex("""Fusion\.globalContent\s*=\s*""")
    private val SENTENCE_SPLIT_REGEX = Regex("""(?<=[.!?。！？])\s+""")
    private val LINE_BREAK_REGEX = Regex("""\r?\n\s*\r?\n|\r?\n""")
    private val HTML_TAG_HINT_REGEX = Regex("""</?[a-zA-Z][a-zA-Z0-9]*[\s/>]""")

    data class StructuredCandidate(
        val blocks: List<ArticleBlock>,
        val headline: String? = null,
        val byline: String? = null,
        val published: String? = null,
        val heroImage: String? = null,
    )

    /**
     * Extracts the best JSON-LD article candidate from all `<script type="application/ld+json">`
     * blocks in [html], preferring the article matching [pageTitle] or carrying the richest body.
     */
    fun extractJsonLd(
        html: String,
        pageTitle: String = "",
    ): StructuredCandidate? {
        val candidates = mutableListOf<StructuredCandidate>()
        for (match in JSON_LD_SCRIPT_REGEX.findAll(html)) {
            val raw = stripScriptWrappers(match.groupValues[1])
            if (raw.isEmpty()) continue
            val parsed = parseJsonOrNull(raw) ?: continue
            collectJsonLdArticles(parsed, candidates)
        }
        if (candidates.isEmpty()) return null
        val titleTokens = titleWordSet(pageTitle)
        return candidates.maxByOrNull { cand ->
            val chars = cand.blocks.sumOf { blockTextLen(it) }
            val headlineBonus =
                if (titleTokens.isNotEmpty() && !cand.headline.isNullOrBlank()) {
                    val overlap = overlapRatio(titleTokens, titleWordSet(cand.headline))
                    1.0 + overlap
                } else {
                    1.0
                }
            chars * headlineBonus
        }
    }

    /** Convenience helper returning decoded paragraph strings from JSON-LD `articleBody`. */
    fun extractJsonLdParagraphs(html: String): List<String> =
        extractJsonLd(html)
            ?.blocks
            ?.filterIsInstance<ArticleBlock.Paragraph>()
            ?.map { it.text }
            ?: emptyList()

    /**
     * Extracts article blocks from SSR hydration JSON (`Fusion.globalContent` or
     * `__NEXT_DATA__`) when present on the page.
     */
    fun extractHydration(
        html: String,
        baseUrl: String,
    ): StructuredCandidate? {
        val fusion = extractFusionGlobalContent(html, baseUrl)
        val nextData = extractNextData(html, baseUrl)
        if (fusion == null) return nextData
        if (nextData == null) return fusion
        val fusionChars = fusion.blocks.sumOf { blockTextLen(it) }
        val nextChars = nextData.blocks.sumOf { blockTextLen(it) }
        return if (fusionChars >= nextChars) fusion else nextData
    }

    private fun collectJsonLdArticles(
        node: JsonElement,
        out: MutableList<StructuredCandidate>,
        depth: Int = 0,
    ) {
        if (depth > MAX_JSON_DEPTH) return
        when (node) {
            is JsonArray -> {
                for (item in node) collectJsonLdArticles(item, out, depth + 1)
            }
            is JsonObject -> {
                val types = schemaTypes(node["@type"])
                val isArticle = types.any { it in ARTICLE_SCHEMA_TYPES }
                val hasBody = node.containsKey("articleBody") || node.containsKey("liveBlogUpdate")
                if (isArticle || hasBody) {
                    buildJsonLdCandidate(node)?.let { out += it }
                }
                node["@graph"]?.let { collectJsonLdArticles(it, out, depth + 1) }
                node["mainEntity"]?.let { collectJsonLdArticles(it, out, depth + 1) }
                node["mainEntityOfPage"]?.let {
                    if (it is JsonObject) collectJsonLdArticles(it, out, depth + 1)
                }
            }
            else -> Unit
        }
    }

    private fun buildJsonLdCandidate(obj: JsonObject): StructuredCandidate? {
        val blocks = mutableListOf<ArticleBlock>()
        val seen = HashSet<String>()

        val rawBody = extractStringOrList(obj["articleBody"])
        for (chunk in rawBody) {
            appendFormattedProse(chunk, blocks, seen)
        }

        // LiveBlogPosting updates carry headline + articleBody/text per update.
        val updates = obj["liveBlogUpdate"]
        if (updates is JsonArray) {
            for (item in updates) {
                if (item !is JsonObject) continue
                val updateHead = stringField(item["headline"])?.let { cleanDecoded(it) }
                if (!updateHead.isNullOrBlank() && updateHead.length in 3..200 && seen.add(updateHead)) {
                    blocks += ArticleBlock.Heading(updateHead)
                }
                val updateText =
                    extractStringOrList(item["articleBody"]).ifEmpty {
                        extractStringOrList(item["text"])
                    }
                for (chunk in updateText) {
                    appendFormattedProse(chunk, blocks, seen)
                }
            }
        }

        val headline = stringField(obj["headline"])?.let { cleanDecoded(it) }
        val byline = extractAuthorName(obj["author"])
        val published = stringField(obj["datePublished"])
        val heroImage = extractImageUrl(obj["image"])

        if (blocks.isEmpty() && headline == null && byline == null && published == null && heroImage == null) {
            return null
        }
        return StructuredCandidate(
            blocks = blocks,
            headline = headline,
            byline = byline,
            published = published,
            heroImage = heroImage,
        )
    }

    private fun extractFusionGlobalContent(
        html: String,
        baseUrl: String,
    ): StructuredCandidate? {
        val marker = FUSION_MARKER_REGEX.find(html) ?: return null
        val jsonText = sliceBalancedJsonObject(html, marker.range.last + 1) ?: return null
        val root = parseJsonOrNull(jsonText) as? JsonObject ?: return null
        val elements = root["content_elements"] as? JsonArray ?: return null

        val blocks = mutableListOf<ArticleBlock>()
        val seen = HashSet<String>()
        for (el in elements) {
            if (el !is JsonObject) continue
            val type = stringField(el["type"])?.lowercase().orEmpty()
            when (type) {
                "text", "raw_html", "quote", "blockquote" -> {
                    val content = stringField(el["content"]) ?: continue
                    appendFormattedProse(content, blocks, seen)
                }
                "header" -> {
                    val content = stringField(el["content"])?.let { stripInlineHtml(it) } ?: continue
                    if (content.length in 3..240 && seen.add(content)) {
                        blocks += ArticleBlock.Heading(content)
                    }
                }
                "list" -> {
                    val items = el["items"] as? JsonArray ?: continue
                    for (item in items) {
                        val content =
                            (item as? JsonObject)?.let { stringField(it["content"]) }
                                ?: stringField(item)
                                ?: continue
                        appendFormattedProse(content, blocks, seen)
                    }
                }
                "image" -> {
                    val rawUrl = stringField(el["url"]) ?: continue
                    val resolved = ArticleExtractor.resolveUrl(baseUrl, rawUrl) ?: continue
                    val caption = stringField(el["caption"])?.let { cleanDecoded(it) }
                    blocks += ArticleBlock.Image(resolved, caption)
                }
            }
        }
        if (blocks.isEmpty()) return null
        val headline =
            (root["headlines"] as? JsonObject)?.let { stringField(it["basic"]) }?.let { cleanDecoded(it) }
        val published = stringField(root["display_date"]) ?: stringField(root["publish_date"])
        return StructuredCandidate(blocks = blocks, headline = headline, published = published)
    }

    private fun extractNextData(
        html: String,
        baseUrl: String,
    ): StructuredCandidate? {
        val match = NEXT_DATA_SCRIPT_REGEX.find(html) ?: return null
        val raw = match.groupValues[1].trim()
        if (raw.isEmpty() || raw.length > MAX_NEXT_DATA_CHARS) return null
        val root = parseJsonOrNull(raw) as? JsonObject ?: return null
        val props = root["props"] as? JsonObject ?: return null
        val pageProps = props["pageProps"] as? JsonObject ?: return null

        val best = mutableListOf<ArticleBlock>()
        walkNextDataForArticle(pageProps, baseUrl, best, depth = 0)
        if (best.count { it is ArticleBlock.Paragraph } < 2) return null
        return StructuredCandidate(blocks = best)
    }

    private fun walkNextDataForArticle(
        node: JsonElement,
        baseUrl: String,
        best: MutableList<ArticleBlock>,
        depth: Int,
    ) {
        if (depth > MAX_NEXT_DATA_DEPTH) return
        when (node) {
            is JsonObject -> {
                // Direct articleBody / bodyHtml string field on an article object
                val direct =
                    stringField(node["articleBody"])
                        ?: stringField(node["bodyText"])
                        ?: stringField(node["bodyHtml"])
                if (direct != null && direct.length >= 200) {
                    val candidate = mutableListOf<ArticleBlock>()
                    appendFormattedProse(direct, candidate, HashSet())
                    replaceIfRicher(best, candidate)
                }
                // Structured block arrays (elements / blocks / paragraphs / content)
                for (key in NEXT_ARRAY_KEYS) {
                    val arr = node[key] as? JsonArray ?: continue
                    val candidate = extractTypedBlockArray(arr, baseUrl)
                    replaceIfRicher(best, candidate)
                }
                for ((k, v) in node) {
                    if (k.lowercase() in NEXT_SKIP_KEYS) continue
                    walkNextDataForArticle(v, baseUrl, best, depth + 1)
                }
            }
            is JsonArray -> {
                if (node.size <= 64) {
                    for (item in node) walkNextDataForArticle(item, baseUrl, best, depth + 1)
                }
            }
            else -> Unit
        }
    }

    private fun extractTypedBlockArray(
        arr: JsonArray,
        baseUrl: String,
    ): List<ArticleBlock> {
        val blocks = mutableListOf<ArticleBlock>()
        val seen = HashSet<String>()
        for (item in arr) {
            val obj = item as? JsonObject ?: continue
            val type = (stringField(obj["type"]) ?: stringField(obj["__typename"]) ?: "").lowercase()
            if (type in NEXT_PROSE_TYPES) {
                val text = extractBlockText(obj)
                if (text != null) appendFormattedProse(text, blocks, seen)
            } else if (type in NEXT_HEADING_TYPES) {
                val text = extractBlockText(obj)?.let { stripInlineHtml(it) }
                if (text != null && text.length in 3..200 && seen.add(text)) {
                    blocks += ArticleBlock.Heading(text)
                }
            } else if (type == "image") {
                val url = stringField(obj["url"]) ?: stringField(obj["src"])
                val resolved = url?.let { ArticleExtractor.resolveUrl(baseUrl, it) }
                if (resolved != null) blocks += ArticleBlock.Image(resolved)
            }
        }
        return blocks
    }

    private fun extractBlockText(obj: JsonObject): String? {
        stringField(obj["text"])?.let { return it }
        stringField(obj["value"])?.let { return it }
        stringField(obj["content"])?.let { return it }
        stringField(obj["html"])?.let { return it }
        val fields = obj["fields"] as? JsonArray
        if (fields != null && fields.isNotEmpty()) {
            val first = fields[0] as? JsonObject
            first?.let { stringField(it["value"]) ?: stringField(it["text"]) }?.let { return it }
        }
        val model = obj["model"] as? JsonObject
        if (model != null) {
            stringField(model["text"])?.let { return it }
        }
        return null
    }

    private fun replaceIfRicher(
        best: MutableList<ArticleBlock>,
        candidate: List<ArticleBlock>,
    ) {
        if (candidate.count { it is ArticleBlock.Paragraph } < 2) return
        val candChars = candidate.sumOf { blockTextLen(it) }
        val bestChars = best.sumOf { blockTextLen(it) }
        if (candChars > bestChars) {
            best.clear()
            best.addAll(candidate)
        }
    }

    internal fun appendFormattedProse(
        raw: String,
        out: MutableList<ArticleBlock>,
        seen: MutableSet<String>,
    ) {
        val paragraphs =
            if (HTML_TAG_HINT_REGEX.containsMatchIn(raw)) {
                extractParagraphsFromEmbeddedHtml(raw)
            } else {
                splitProseToParagraphs(cleanDecoded(raw))
            }
        for (p in paragraphs) {
            if (ArticleBoilerplate.isKeepableParagraph(p, insideMain = true) && seen.add(p)) {
                out += ArticleBlock.Paragraph(p)
            }
        }
    }

    private fun extractParagraphsFromEmbeddedHtml(htmlFragment: String): List<String> {
        val doc = HtmlDom.parse(htmlFragment)
        val out = mutableListOf<String>()

        fun walk(el: HtmlElement) {
            for (child in el.children) {
                if (child !is HtmlElement) continue
                when (child.tag) {
                    "p", "blockquote", "li" -> {
                        val t = child.textContent().trim()
                        if (t.isNotEmpty()) out += t
                    }
                    else -> walk(child)
                }
            }
        }
        walk(doc)
        if (out.isNotEmpty()) return out
        return splitProseToParagraphs(doc.textContent())
    }

    internal fun splitProseToParagraphs(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val lines =
            LINE_BREAK_REGEX
                .split(trimmed)
                .map { collapseInlineSpaces(it) }
                .filter { it.isNotEmpty() }
        return lines.flatMap { paragraph ->
            if (paragraph.length <= MAX_SINGLE_PARAGRAPH_CHARS) {
                listOf(paragraph)
            } else {
                val sentences = SENTENCE_SPLIT_REGEX.split(paragraph)
                if (sentences.size <= 1) {
                    listOf(paragraph)
                } else {
                    val grouped = mutableListOf<String>()
                    val current = StringBuilder()
                    for (sentence in sentences) {
                        if (current.length >= TARGET_GROUPED_PARAGRAPH_CHARS) {
                            grouped += current.toString().trim()
                            current.clear()
                        }
                        if (current.isNotEmpty()) current.append(' ')
                        current.append(sentence)
                    }
                    if (current.isNotBlank()) grouped += current.toString().trim()
                    grouped
                }
            }
        }
    }

    private fun stripInlineHtml(raw: String): String {
        val decoded = HtmlEntities.decode(raw, decodeDoubleTypography = true)
        return if ('<' in decoded && '>' in decoded) {
            HtmlDom.parse(decoded).textContent().trim()
        } else {
            collapseInlineSpaces(decoded)
        }
    }

    private fun cleanDecoded(raw: String): String = HtmlEntities.decode(raw, decodeDoubleTypography = true).trim()

    private fun collapseInlineSpaces(text: String): String {
        val sb = StringBuilder(text.length)
        var pendingSpace = false
        for (i in 0 until text.length) {
            val c = text[i]
            if (c.isWhitespace()) {
                if (sb.isNotEmpty()) pendingSpace = true
            } else {
                if (pendingSpace) {
                    sb.append(' ')
                    pendingSpace = false
                }
                sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun stripScriptWrappers(raw: String): String {
        var s = raw.trim()
        if (s.startsWith("<!--")) s = s.removePrefix("<!--").trim()
        if (s.endsWith("-->")) s = s.removeSuffix("-->").trim()
        if (s.startsWith("<![CDATA[")) s = s.removePrefix("<![CDATA[").trim()
        if (s.endsWith("]]>")) s = s.removeSuffix("]]>").trim()
        return s
    }

    private fun parseJsonOrNull(text: String): JsonElement? =
        try {
            lenientJson.parseToJsonElement(text)
        } catch (_: Exception) {
            null
        }

    /** Slices one balanced `{ ... }` JSON object starting at [startIndex], ignoring braces inside strings. */
    internal fun sliceBalancedJsonObject(
        source: String,
        startIndex: Int,
    ): String? {
        var i = startIndex
        while (i < source.length && source[i].isWhitespace()) i++
        if (i >= source.length || source[i] != '{') return null
        val start = i
        var depth = 0
        var inString = false
        var escaped = false
        val limit = minOf(source.length, start + MAX_BALANCED_JSON_CHARS)
        while (i < limit) {
            val c = source[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return source.substring(start, i + 1)
                    }
                }
            }
            i++
        }
        return null
    }

    private fun schemaTypes(el: JsonElement?): List<String> =
        when (el) {
            is JsonPrimitive -> listOfNotNull(el.contentOrNull?.lowercase())
            is JsonArray -> el.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase() }
            else -> emptyList()
        }

    private fun extractStringOrList(el: JsonElement?): List<String> =
        when (el) {
            is JsonPrimitive -> listOfNotNull(el.contentOrNull?.takeIf { it.isNotBlank() })
            is JsonArray -> el.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }
            else -> emptyList()
        }

    private fun stringField(el: JsonElement?): String? =
        (el as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun extractAuthorName(el: JsonElement?): String? =
        when (el) {
            is JsonPrimitive -> el.contentOrNull?.takeIf { it.isNotBlank() }
            is JsonObject -> stringField(el["name"])
            is JsonArray ->
                el
                    .mapNotNull { extractAuthorName(it) }
                    .takeIf { it.isNotEmpty() }
                    ?.joinToString(", ")
            else -> null
        }?.let { cleanDecoded(it) }

    private fun extractImageUrl(el: JsonElement?): String? =
        when (el) {
            is JsonPrimitive -> el.contentOrNull?.takeIf { it.isNotBlank() }
            is JsonObject -> stringField(el["url"]) ?: stringField(el["contentUrl"])
            is JsonArray -> el.firstNotNullOfOrNull { extractImageUrl(it) }
            else -> null
        }

    private fun blockTextLen(block: ArticleBlock): Int =
        when (block) {
            is ArticleBlock.Paragraph -> block.text.length
            is ArticleBlock.Heading -> block.text.length
            is ArticleBlock.Image -> 0
        }

    internal fun titleWordSet(title: String): Set<String> {
        val out = HashSet<String>()
        val word = StringBuilder()
        for (i in 0 until title.length) {
            val c = title[i]
            if (ArticleBoilerplate.isCjkChar(c)) {
                if (word.length >= 4) out += word.toString()
                word.setLength(0)
                // Add CJK bigrams for Chinese/Japanese/Korean title overlap
                if (i + 1 < title.length && ArticleBoilerplate.isCjkChar(title[i + 1])) {
                    out += title.substring(i, i + 2)
                }
            } else if (c.isLetter()) {
                word.append(c.lowercaseChar())
            } else {
                if (word.length >= 4) out += word.toString()
                word.setLength(0)
            }
        }
        if (word.length >= 4) out += word.toString()
        return out
    }

    internal fun overlapRatio(
        titleWords: Set<String>,
        bodyWords: Set<String>,
    ): Double {
        if (titleWords.isEmpty()) return 0.0
        var hits = 0
        for (w in titleWords) {
            if (w in bodyWords) hits++
        }
        return hits.toDouble() / titleWords.size
    }

    private val NEXT_ARRAY_KEYS = listOf("elements", "blocks", "paragraphs", "body", "content")
    private val NEXT_PROSE_TYPES = setOf("p", "paragraph", "text", "html", "body", "quote", "blockquote", "richtext")
    private val NEXT_HEADING_TYPES = setOf("h2", "h3", "h4", "heading", "header", "subheading", "crosshead")
    private val NEXT_SKIP_KEYS =
        setOf("related", "recommended", "navigation", "nav", "menu", "footer", "header", "ads", "teasers", "mostread")

    private const val MAX_JSON_DEPTH = 12
    private const val MAX_NEXT_DATA_DEPTH = 8
    private const val MAX_NEXT_DATA_CHARS = 2_000_000
    private const val MAX_BALANCED_JSON_CHARS = 2_000_000
    private const val MAX_SINGLE_PARAGRAPH_CHARS = 600
    private const val TARGET_GROUPED_PARAGRAPH_CHARS = 240
}
