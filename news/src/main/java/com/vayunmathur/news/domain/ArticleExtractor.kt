package com.vayunmathur.news.domain

/**
 * Readability-style on-device extraction. Scores candidate containers by
 * paragraph text density (Readability's core idea), then walks the winner
 * in document order keeping paragraphs, headings, list items, quotes and
 * inline images — dropping navigation, ads, related-links and share chrome
 * by tag, class/id hint and link density. Pure: same input, same output.
 */
object ArticleExtractor {
    private val chromeTags =
        setOf(
            "nav",
            "header",
            "footer",
            "aside",
            "form",
            "button",
            "select",
            "textarea",
            "input",
            "figure",
            "figcaption",
        )
    private val chromeHints =
        listOf(
            "nav",
            "menu",
            "sidebar",
            "footer",
            "header",
            "advert",
            "promo",
            "related",
            "recommend",
            "share",
            "social",
            "newsletter",
            "cookie",
            "consent",
            "paywall",
            "subscribe",
            "signup",
            "sign-up",
            "breadcrumb",
            "pagination",
            "comment",
            "toolbar",
            "masthead",
            "outbrain",
            "taboola",
        )
    private val dropPhrases =
        listOf(
            "read more",
            "read next",
            "sign up",
            "subscribe to",
            "already a subscriber",
            "share this",
            "follow us",
            "advertisement",
            "click here",
            "support our journalism",
            "start your free trial",
            "create a free account",
            "sign in to continue",
            "log in to continue",
        )

    /**
     * Paywall / meter boilerplate that leaks into extracted bodies when
     * a metered page renders its wall inside the article container
     * ("This is your last free story", "You have 2 free articles
     * left", ...). Any paragraph carrying one of these is wall text,
     * never article prose, wherever it appears in the paragraph.
     */
    private val paywallPhrases =
        listOf(
            "last free article",
            "last free story",
            "free articles left",
            "free stories left",
            "free article remaining",
            "articles remaining this month",
            "subscribe to read",
            "subscribe to continue",
            "subscription required",
            "subscribers only",
            "for subscribers only",
            "this article is for subscribers",
            "you've reached your limit",
            "you have reached your limit",
            "you've reached the limit",
            "unlock this article",
            "continue reading with a subscription",
        )

    fun extract(
        html: String,
        url: String,
    ): ExtractedArticle {
        val doc = HtmlDom.parse(html)
        val metas = collectMetaMap(doc)
        val title =
            metas["og:title"]
                ?: doc.first("h1")?.textContent()?.takeIf { it.isNotBlank() }
                ?: doc
                    .first("title")
                    ?.textContent()
                    ?.substringBefore(" | ")
                    ?.substringBefore(" - ")
                ?: ""
        val byline =
            metas["author"]
                ?: metas["article:author"]
                ?: findFirstAuthorLink(doc)
        val published =
            metas["article:published_time"]
                ?: doc.first("time")?.attr("datetime")
        val hero = metas["og:image"]?.let { resolveUrl(url, it) }
        val main = pickMain(doc)
        val blocks = mutableListOf<ArticleBlock>()
        val seen = HashSet<String>()
        if (main != null) collectBlocks(main, url, blocks, seen)
        // Paragraph-poor winners (JS-shell / unusual markup): fall back
        // to every paragraph in the document, then to a JSON-LD
        // `articleBody`, so a readable page does not render as an
        // empty reader.
        if (blocks.count { it is ArticleBlock.Paragraph } < 2) {
            val body = doc.first("body") ?: doc
            collectBlocks(body, url, blocks, seen)
        }
        if (blocks.none { it is ArticleBlock.Paragraph }) {
            for (paragraph in jsonLdArticleBody(html)) {
                if (isKeepableParagraph(paragraph) && seen.add(paragraph)) {
                    blocks += ArticleBlock.Paragraph(paragraph)
                }
            }
        }
        if (hero != null && blocks.none { it is ArticleBlock.Image && it.url == hero }) {
            blocks.add(0, ArticleBlock.Image(hero))
        }
        return ExtractedArticle(
            url = url,
            title = title.trim(),
            byline = byline?.trim()?.takeIf { it.isNotEmpty() },
            publishedAtMillis = DateParsing.parseMillis(published),
            heroImageUrl = hero,
            blocks = blocks,
        )
    }

    /** Single DOM walk collecting every non-blank `<meta>` property/name -> content. */
    private fun collectMetaMap(doc: HtmlElement): Map<String, String> {
        val out = HashMap<String, String>(16)

        fun walk(node: HtmlNode) {
            if (node !is HtmlElement) return
            if (node.tag == "meta") {
                val content = node.attr("content")?.takeIf { it.isNotBlank() }
                if (content != null) {
                    node.attr("property")?.let { out.putIfAbsent(it, content) }
                    node.attr("name")?.let { out.putIfAbsent(it, content) }
                }
                return
            }
            for (child in node.children) walk(child)
        }
        for (child in doc.children) walk(child)
        return out
    }

    private fun findFirstAuthorLink(doc: HtmlElement): String? {
        fun walk(node: HtmlNode): String? {
            if (node !is HtmlElement) return null
            if (node.tag == "a" && node.attr("rel") == "author") return node.textContent()
            for (child in node.children) {
                walk(child)?.let { return it }
            }
            return null
        }
        for (child in doc.children) {
            walk(child)?.let { return it }
        }
        return null
    }

    /** Bottom-up aggregate stats for a single O(N) pass over the DOM. */
    private class SubtreeStats(
        val textLen: Int,
        val linkTextLen: Int,
        val pScore: Double,
    )

    private fun collapsedLength(text: String): Int {
        var len = 0
        var pendingSpace = false
        for (i in 0 until text.length) {
            val c = text[i]
            if (c.isWhitespace()) {
                if (len > 0) pendingSpace = true
            } else {
                if (pendingSpace) {
                    len++
                    pendingSpace = false
                }
                len++
            }
        }
        return len
    }

    /**
     * The element with the highest paragraph-density score wins, like Readability.
     * Computed in a single O(N) post-order traversal instead of nested `findAll`
     * + `textContent()` walks per candidate container.
     */
    private fun pickMain(doc: HtmlElement): HtmlElement? {
        val buckets = Array(4) { ArrayList<Pair<HtmlElement, Double>>() }

        fun visit(node: HtmlNode): SubtreeStats {
            if (node is HtmlText) {
                return SubtreeStats(textLen = collapsedLength(node.text), linkTextLen = 0, pScore = 0.0)
            }
            val el = node as HtmlElement
            var childTextLen = 0
            var childLinkLen = 0
            var childPScore = 0.0
            for (child in el.children) {
                val stats = visit(child)
                if (stats.textLen > 0) {
                    if (childTextLen > 0) childTextLen++
                    childTextLen += stats.textLen
                }
                childLinkLen += stats.linkTextLen
                childPScore += stats.pScore
            }

            val bucketIndex =
                when (el.tag) {
                    "article" -> 0
                    "main" -> 1
                    "div" -> 2
                    "section" -> 3
                    else -> -1
                }
            if (bucketIndex >= 0 && !isChrome(el)) {
                val totalText = childTextLen.coerceAtLeast(1)
                var score = childPScore * (1.0 - childLinkLen.toDouble() / totalText).coerceIn(0.0, 1.0)
                if (bucketIndex <= 1) score *= 1.5
                buckets[bucketIndex].add(el to score)
            }

            var selfPScore = childPScore
            if (el.tag == "p" && childTextLen >= 40) {
                val pText = el.textContent()
                val len = pText.length
                if (len >= 40) {
                    selfPScore += len + if (',' in pText) 20.0 else 0.0
                }
            }
            val selfLinkLen = if (el.tag == "a") childTextLen else childLinkLen
            return SubtreeStats(textLen = childTextLen, linkTextLen = selfLinkLen, pScore = selfPScore)
        }

        for (child in doc.children) visit(child)

        var best: HtmlElement? = null
        var bestScore = -1.0
        for (bucket in buckets) {
            for ((el, score) in bucket) {
                if (score > bestScore) {
                    bestScore = score
                    best = el
                }
            }
        }
        return best ?: doc.first("body") ?: doc
    }

    private fun collectBlocks(
        element: HtmlElement,
        baseUrl: String,
        out: MutableList<ArticleBlock>,
        seen: MutableSet<String>,
    ) {
        for (child in element.children) {
            if (child !is HtmlElement || isChrome(child)) continue
            when (child.tag) {
                "p", "blockquote", "li" -> {
                    val text = child.textContent()
                    if (isKeepableParagraph(text) && seen.add(text)) {
                        out += ArticleBlock.Paragraph(text)
                    }
                }
                "h2", "h3", "h4" -> {
                    val text = child.textContent()
                    if (text.length in 3..200 && seen.add(text)) out += ArticleBlock.Heading(text)
                }
                "img" -> imageOf(child, baseUrl)?.let { out += it }
                else -> collectBlocks(child, baseUrl, out, seen)
            }
        }
    }

    private fun imageOf(
        img: HtmlElement,
        baseUrl: String,
    ): ArticleBlock.Image? {
        val raw = img.attr("src") ?: img.attr("data-src") ?: return null
        if (raw.startsWith("data:") || raw.contains("pixel") || raw.contains("tracker")) return null
        val resolved = resolveUrl(baseUrl, raw) ?: return null
        return ArticleBlock.Image(resolved, img.attr("alt")?.takeIf { it.isNotBlank() })
    }

    private fun isKeepableParagraph(text: String): Boolean {
        if (text.length < 40) return false
        val lower = text.lowercase()
        if (paywallPhrases.any { lower.contains(it) }) return false
        if (dropPhrases.any { lower.contains(it) }) return false
        return true
    }

    /**
     * Paragraphs from a JSON-LD `articleBody` string embedded in the
     * page (common on JS-heavy publisher pages whose rendered HTML
     * carries no plain `<p>` body). Returns the decoded paragraphs in
     * order; empty when the page carries no such field.
     */
    internal fun jsonLdArticleBody(html: String): List<String> {
        val key = "\"articleBody\""
        val keyIndex = html.indexOf(key)
        if (keyIndex < 0) return emptyList()
        var i = html.indexOf(':', keyIndex + key.length)
        if (i < 0) return emptyList()
        i++
        while (i < html.length && html[i].isWhitespace()) i++
        if (i >= html.length || html[i] != '"') return emptyList()
        i++
        val out = StringBuilder()
        while (i < html.length) {
            val c = html[i]
            when {
                c == '\\' && i + 1 < html.length -> {
                    when (val esc = html[i + 1]) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        'r' -> out.append('\r')
                        'u' -> {
                            val hex = html.substring(i + 2, minOf(i + 6, html.length))
                            val code = hex.toIntOrNull(16)
                            if (code != null) {
                                out.append(code.toChar())
                                i += 4
                            } else {
                                out.append('u')
                            }
                        }
                        else -> out.append(esc)
                    }
                    i += 2
                }
                c == '"' -> break
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        val raw =
            out
                .toString()
                .split(Regex("\\n\\s*\\n|\\n"))
                .map { it.trim() }
                .filter { it.length >= 40 }
        // Some publishers ship the whole body as one newline-less
        // block; split those on sentence boundaries into readable
        // paragraphs instead of one wall of text.
        return raw.flatMap { paragraph ->
            if (paragraph.length <= 600) {
                listOf(paragraph)
            } else {
                val sentences = paragraph.split(Regex("(?<=[.!?])\\s+"))
                val grouped = mutableListOf<String>()
                val current = StringBuilder()
                for (sentence in sentences) {
                    if (current.length >= 240) {
                        grouped += current.toString().trim()
                        current.clear()
                    }
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(sentence)
                }
                if (current.isNotBlank()) grouped += current.toString().trim()
                grouped.filter { it.length >= 40 }
            }
        }
    }

    private fun isChrome(element: HtmlElement): Boolean {
        if (element.tag in chromeTags) return true
        val hint = ((element.attr("class") ?: "") + " " + (element.attr("id") ?: "")).lowercase()
        if (hint.isNotBlank() && chromeHints.any { hint.contains(it) }) {
            // Metered/layout wrappers name themselves paywall,
            // sidebar or taboola while carrying the article itself
            // (Spectator wraps the whole body in an
            // "article-inline-paywall" div; NYPost puts the article
            // in a "layout--sidebar" div). A hint must not prune a
            // subtree that is mostly prose: trust it only when the
            // text is short or link-dominated, like a real widget.
            val text = element.textContent()
            if (text.length > 600) {
                val linkLen = element.findAll("a").sumOf { it.textContent().length }
                if (linkLen.toDouble() / text.length < 0.5) return false
            }
            return true
        }
        // A block that is mostly links is navigation, not prose.
        val textLen = element.textContent().length
        if (textLen > 0 && (element.tag == "ul" || element.tag == "div")) {
            val linkLen = element.findAll("a").sumOf { it.textContent().length }
            if (linkLen.toDouble() / textLen > 0.7 && textLen < 600) return true
        }
        return false
    }

    internal fun resolveUrl(
        base: String,
        raw: String,
    ): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.any { it.isISOControl() }) return null
        if (SitemapParser.isHttpUrl(value)) return value
        if (hasExplicitScheme(value)) return null
        val parsedBase = parseHttpBase(base) ?: return null
        return resolveAgainstBase(parsedBase, value)
    }

    private fun hasExplicitScheme(value: String): Boolean {
        val colon = value.indexOf(':')
        if (colon <= 0) return false
        val slash = value.indexOf('/')
        if (slash in 0 until colon) return false
        return value.substring(0, colon).all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }
    }

    private data class HttpBase(
        val scheme: String,
        val host: String,
        val rawBase: String,
        val authorityStart: Int,
    )

    private fun parseHttpBase(base: String): HttpBase? {
        val trimmed = base.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd < 0) return null
        val scheme = trimmed.substring(0, schemeEnd).lowercase()
        if (scheme != "http" && scheme != "https") return null
        val authorityStart = schemeEnd + 3
        val host = trimmed.substring(authorityStart).substringBefore('/').substringBefore('?')
        if (host.isEmpty()) return null
        return HttpBase(scheme, host, trimmed, authorityStart)
    }

    private fun resolveAgainstBase(
        base: HttpBase,
        value: String,
    ): String =
        when {
            value.startsWith("//") -> "${base.scheme}:$value"
            value.startsWith("/") -> "${base.scheme}://${base.host}$value"
            value.startsWith("./") -> "${base.scheme}://${base.host}/${value.drop(2)}"
            else -> {
                val baseNoQuery = base.rawBase.substringBefore('?')
                val lastSlash = baseNoQuery.lastIndexOf('/')
                val dir =
                    if (lastSlash >= base.authorityStart) {
                        baseNoQuery.substring(0, lastSlash)
                    } else {
                        "${base.scheme}://${base.host}"
                    }
                "$dir/$value"
            }
        }
}
