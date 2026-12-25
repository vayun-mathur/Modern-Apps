package com.vayunmathur.news.domain

import java.util.IdentityHashMap

/**
 * Multi-stage on-device article extraction:
 * 1. Single-pass bottom-up DOM readability scoring (skipping chrome subtrees
 *    so interleaved ads/asides never penalize `<article>`), leaf prose `<div>`
 *    support, multi-sibling block aggregation, and title-overlap re-ranking.
 * 2. Structured data extraction (JSON-LD `NewsArticle`/`LiveBlogPosting` +
 *    SSR hydration JSON for Arc `Fusion.globalContent` and Next.js `__NEXT_DATA__`).
 * 3. Quality-based best-candidate selection favoring DOM formatting when
 *    coverage matches and upgrading to structured data when DOM is truncated,
 *    empty, or off-topic.
 *
 * Pure: same input, same output.
 */
object ArticleExtractor {
    private val AMP_LINK_REL_FIRST =
        Regex(
            """<link\b[^>]*\brel\s*=\s*["'][^"']*\bamphtml\b[^"']*["'][^>]*\bhref\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
    private val AMP_LINK_HREF_FIRST =
        Regex(
            """<link\b[^>]*\bhref\s*=\s*["']([^"']+)["'][^>]*\brel\s*=\s*["'][^"']*\bamphtml\b[^"']*["']""",
            RegexOption.IGNORE_CASE,
        )

    private val BLOCK_CHILD_TAGS =
        setOf(
            "address",
            "article",
            "aside",
            "blockquote",
            "div",
            "dl",
            "fieldset",
            "figure",
            "footer",
            "form",
            "h1",
            "h2",
            "h3",
            "h4",
            "h5",
            "h6",
            "header",
            "main",
            "nav",
            "ol",
            "p",
            "pre",
            "section",
            "table",
            "ul",
        )

    private val TRAILING_PROMO_PATTERNS =
        listOf(
            "follow ",
            "you can contact ",
            "is a senior writer at ",
            "is a news editor at ",
            "is a staff writer at ",
            "is a reporter at ",
            "send your story ideas",
            "for more information, visit ",
        )

    fun extract(
        html: String,
        url: String,
    ): ExtractedArticle {
        val doc = HtmlDom.parse(html)
        val metas = collectMetaMap(doc)
        val rawTitle =
            metas["og:title"]
                ?: doc.first("h1")?.textContent()?.takeIf { it.isNotBlank() }
                ?: doc
                    .first("title")
                    ?.textContent()
                    ?.substringBefore(" | ")
                    ?.substringBefore(" - ")
                ?: ""

        val jsonLd =
            if (html.contains("ld+json", ignoreCase = true)) {
                StructuredArticleExtractor.extractJsonLd(html, rawTitle)
            } else {
                null
            }

        val title = (rawTitle.takeIf { it.isNotBlank() } ?: jsonLd?.headline ?: "").trim()
        val byline =
            metas["author"]
                ?: metas["article:author"]
                ?: findFirstAuthorLink(doc)
                ?: jsonLd?.byline
        val published =
            metas["article:published_time"]
                ?: jsonLd?.published
                ?: doc.first("time")?.attr("datetime")
        val hero = (metas["og:image"] ?: jsonLd?.heroImage)?.let { resolveUrl(url, it) }

        val titleWords = StructuredArticleExtractor.titleWordSet(title)
        val domBlocks = extractDomBlocks(doc, url, titleWords)

        val domTextChars = weightedBlocksChars(domBlocks)
        val domOverlap = blocksTitleOverlap(domBlocks, titleWords)
        val domParagraphs = domBlocks.count { it is ArticleBlock.Paragraph }

        val needsHydration =
            domParagraphs < 2 ||
                domTextChars < 600 ||
                (titleWords.size >= 3 && domOverlap < 0.15)
        val hydration =
            if (needsHydration && (html.contains("Fusion.globalContent") || html.contains("__NEXT_DATA__"))) {
                StructuredArticleExtractor.extractHydration(html, url)
            } else {
                null
            }

        val chosen = pickBestBlocks(domBlocks, jsonLd?.blocks, hydration?.blocks, titleWords)
        val finalBlocks = trimTrailingPromos(chosen).toMutableList()

        if (hero != null && finalBlocks.none { it is ArticleBlock.Image && it.url == hero }) {
            finalBlocks.add(0, ArticleBlock.Image(hero))
        }
        return ExtractedArticle(
            url = url,
            title = title,
            byline = byline?.trim()?.takeIf { it.isNotEmpty() },
            publishedAtMillis = DateParsing.parseMillis(published),
            heroImageUrl = hero,
            blocks = finalBlocks,
        )
    }

    /**
     * Discovers an advertised `<link rel="amphtml" href="...">` URL in [html],
     * resolved against [baseUrl], or null when absent/invalid.
     */
    fun findAmpHtmlUrl(
        html: String,
        baseUrl: String,
    ): String? {
        if (!html.contains("amphtml", ignoreCase = true)) return null
        val raw =
            AMP_LINK_REL_FIRST.find(html)?.groupValues?.get(1)
                ?: AMP_LINK_HREF_FIRST.find(html)?.groupValues?.get(1)
                ?: return null
        val decoded = HtmlEntities.decode(raw)
        val resolved = resolveUrl(baseUrl, decoded) ?: return null
        return resolved.takeIf { it != baseUrl }
    }

    /** Convenience accessor kept for unit tests and direct JSON-LD checks. */
    internal fun jsonLdArticleBody(html: String): List<String> =
        StructuredArticleExtractor.extractJsonLdParagraphs(html)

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
        val pCount: Int,
        val hasBlockChild: Boolean,
    )

    private data class ScoredContainer(
        val element: HtmlElement,
        val rawScore: Double,
        val isPositive: Boolean,
    )

    private fun extractDomBlocks(
        doc: HtmlElement,
        url: String,
        titleWords: Set<String>,
    ): List<ArticleBlock> {
        val parentMap = IdentityHashMap<HtmlElement, HtmlElement>()
        val topCandidates = scoreContainers(doc, parentMap)

        var bestContainer: HtmlElement? = null
        var bestBlocks: List<ArticleBlock> = emptyList()
        var bestRank = -1.0

        for (cand in topCandidates) {
            val blocks = collectFromContainer(cand.element, url, insideMain = true)
            val weighted = weightedBlocksChars(blocks)
            if (weighted == 0) continue
            val overlap = blocksTitleOverlap(blocks, titleWords)
            val pCount = blocks.count { it is ArticleBlock.Paragraph }
            val positiveBoost = if (cand.isPositive) 1.35 else 1.0
            val overlapBoost = if (titleWords.size >= 3) 0.4 + 1.6 * overlap else 1.0
            val multiParaBoost = if (pCount >= 2) 1.15 else 0.85
            val rank = weighted * positiveBoost * overlapBoost * multiParaBoost
            if (rank > bestRank) {
                bestRank = rank
                bestContainer = cand.element
                bestBlocks = blocks
            }
        }

        // Multi-sibling block aggregation: if the winning container sits inside a
        // clean parent (e.g. `<article>` holding sibling `<div data-component="text-block">`
        // or ad-interleaved `<div>`/`<section>` siblings), promote to the parent when
        // it adds substantial clean prose without losing title relevance.
        val expanded = maybeExpandToParent(bestContainer, bestBlocks, parentMap, url, titleWords)
        val result = expanded.toMutableList()

        // Paragraph-poor winners (JS-shell / unusual markup): fall back to scanning
        // `<body>` (skipping chrome) with stricter paragraph filtering.
        if (result.count { it is ArticleBlock.Paragraph } < 2) {
            val body = doc.first("body") ?: doc
            val seen = result.mapNotNull { blockTextKey(it) }.toHashSet()
            collectBlocks(body, url, result, seen, insideMain = false)
        }
        return result
    }

    private fun maybeExpandToParent(
        winner: HtmlElement?,
        winnerBlocks: List<ArticleBlock>,
        parentMap: IdentityHashMap<HtmlElement, HtmlElement>,
        url: String,
        titleWords: Set<String>,
    ): List<ArticleBlock> {
        if (winner == null) return winnerBlocks
        var current: HtmlElement = winner
        var currentBlocks = winnerBlocks
        var currentChars = weightedBlocksChars(currentBlocks)
        val baseOverlap = blocksTitleOverlap(currentBlocks, titleWords)

        repeat(2) {
            if (ArticleBoilerplate.isWholeArticleBodyContainer(current)) return currentBlocks
            val parent = parentMap[current] ?: return currentBlocks
            if (parent.tag !in EXPANDABLE_PARENT_TAGS) return currentBlocks
            if (ArticleBoilerplate.isChrome(parent)) return currentBlocks
            val parentBlocks = collectFromContainer(parent, url, insideMain = true)
            val parentChars = weightedBlocksChars(parentBlocks)
            val parentOverlap = blocksTitleOverlap(parentBlocks, titleWords)
            // Promote only when the parent clearly aggregates additional article prose
            // (not giant multi-article feeds or unrelated teaser rails).
            val meaningfulGain = parentChars >= (currentChars * 1.25).toInt() && parentChars - currentChars >= 200
            val boundedGrowth = currentChars == 0 || parentChars <= currentChars * 5
            val keepsRelevance = titleWords.size < 3 || parentOverlap >= baseOverlap - 0.1
            if (meaningfulGain && boundedGrowth && keepsRelevance) {
                current = parent
                currentBlocks = parentBlocks
                currentChars = parentChars
            } else {
                return currentBlocks
            }
        }
        return currentBlocks
    }

    /**
     * Single O(N) bottom-up pass scoring candidate containers while returning
     * zero stats for chrome subtrees so interleaved ads/asides/related rails
     * never penalize `<article>` or `<div class="newsFull_text">`.
     */
    private fun scoreContainers(
        doc: HtmlElement,
        parentMap: IdentityHashMap<HtmlElement, HtmlElement>,
    ): List<ScoredContainer> {
        val candidates = ArrayList<ScoredContainer>(32)

        fun visit(
            node: HtmlNode,
            parent: HtmlElement?,
        ): SubtreeStats {
            if (node is HtmlText) {
                val len = collapsedWeightedLength(node.text)
                return SubtreeStats(textLen = len, linkTextLen = 0, pScore = 0.0, pCount = 0, hasBlockChild = false)
            }
            val el = node as HtmlElement
            if (parent != null) parentMap[el] = parent

            // Fast tag/explicit-hidden chrome short-circuit before walking children.
            // Plain `hidden` attributes are evaluated after walking so React 18 /
            // Next.js Streaming SSR `<div hidden id="S:...">` chunks stay intact.
            if (el.tag in FAST_SKIP_TAGS || ArticleBoilerplate.isExplicitlyHidden(el)) {
                return ZERO_STATS
            }

            var childTextLen = 0
            var childLinkLen = 0
            var childPScore = 0.0
            var childPCount = 0
            var hasBlockChild = false

            for (child in el.children) {
                if (child is HtmlElement && child.tag in BLOCK_CHILD_TAGS) {
                    hasBlockChild = true
                }
                val stats = visit(child, el)
                if (stats.textLen > 0) {
                    if (childTextLen > 0) childTextLen++
                    childTextLen += stats.textLen
                }
                childLinkLen += stats.linkTextLen
                childPScore += stats.pScore
                childPCount += stats.pCount
            }

            if (ArticleBoilerplate.isChrome(el, childTextLen, childLinkLen)) {
                return ZERO_STATS
            }

            val isPositive = ArticleBoilerplate.isPositiveArticleBody(el)
            val isCandidateTag = el.tag == "article" || el.tag == "main" || el.tag == "div" || el.tag == "section"
            if (isCandidateTag && childPScore > 0.0) {
                val totalText = childTextLen.coerceAtLeast(1)
                val linkPenalty = (1.0 - childLinkLen.toDouble() / totalText).coerceIn(0.05, 1.0)
                var score = childPScore * linkPenalty
                when {
                    isPositive -> score *= 2.2
                    el.tag == "article" || el.tag == "main" ->
                        score *= if (ArticleBoilerplate.isTeaserCard(el)) 0.25 else 1.5
                }
                candidates.add(ScoredContainer(el, score, isPositive))
            }

            var selfPScore = childPScore
            var selfPCount = childPCount

            if (el.tag == "p" && childTextLen >= MIN_SCORED_P_WEIGHTED) {
                val pText = el.textContent()
                if (ArticleBoilerplate.isKeepableParagraph(pText, insideMain = true)) {
                    val wLen = ArticleBoilerplate.weightedLength(pText)
                    val commaBonus = if (',' in pText || '،' in pText || '、' in pText) 20.0 else 0.0
                    selfPScore += wLen + commaBonus
                    selfPCount++
                }
            } else if (el.tag == "div" && !hasBlockChild && childTextLen >= MIN_LEAF_DIV_WEIGHTED) {
                // Leaf prose `<div>` (e.g. Newsifier `paragraph-content` or MediaNewsGroup `.body-copy > div`).
                val linkRatio = childLinkLen.toDouble() / childTextLen.coerceAtLeast(1)
                if (linkRatio < 0.35) {
                    val divText = el.textContent()
                    if (ArticleBoilerplate.isKeepableParagraph(divText, insideMain = true)) {
                        selfPScore += ArticleBoilerplate.weightedLength(divText)
                        selfPCount++
                    }
                }
            } else if (el.tag == "blockquote" && !hasBlockChild && childTextLen >= MIN_SCORED_P_WEIGHTED) {
                val qText = el.textContent()
                if (ArticleBoilerplate.isKeepableParagraph(qText, insideMain = true)) {
                    selfPScore += ArticleBoilerplate.weightedLength(qText)
                    selfPCount++
                }
            }

            val selfLinkLen = if (el.tag == "a") childTextLen else childLinkLen
            return SubtreeStats(
                textLen = childTextLen,
                linkTextLen = selfLinkLen,
                pScore = selfPScore,
                pCount = selfPCount,
                hasBlockChild = hasBlockChild,
            )
        }

        for (child in doc.children) visit(child, doc)
        candidates.sortByDescending { it.rawScore }
        return candidates.take(MAX_TOP_CANDIDATES)
    }

    private fun collectFromContainer(
        container: HtmlElement,
        baseUrl: String,
        insideMain: Boolean,
    ): List<ArticleBlock> {
        val blocks = mutableListOf<ArticleBlock>()
        val seen = HashSet<String>()
        collectBlocks(container, baseUrl, blocks, seen, insideMain)
        return blocks
    }

    private fun collectBlocks(
        element: HtmlElement,
        baseUrl: String,
        out: MutableList<ArticleBlock>,
        seen: MutableSet<String>,
        insideMain: Boolean,
    ) {
        for (child in element.children) {
            if (child !is HtmlElement || ArticleBoilerplate.isChrome(child)) continue
            when (child.tag) {
                "p" -> emitProseElement(child, out, seen, insideMain)
                "blockquote" -> {
                    if (hasDescendantTag(child, "p")) {
                        collectBlocks(child, baseUrl, out, seen, insideMain)
                    } else {
                        emitProseElement(child, out, seen, insideMain)
                    }
                }
                "li" -> {
                    val text = child.textContent()
                    // Keep meaningful prose list items; skip link-only nav items.
                    val linkLen = child.findAll("a").sumOf { it.textContent().length }
                    val isNavLink = text.isNotEmpty() && linkLen.toDouble() / text.length > 0.75
                    if (!isNavLink && ArticleBoilerplate.isKeepableParagraph(text, insideMain = false)) {
                        addUniqueParagraph(text, out, seen)
                    }
                }
                "h2", "h3", "h4" -> {
                    val text = child.textContent()
                    if (text.length in 3..200 && !ArticleBoilerplate.isBoilerplateText(text)) {
                        val key = normalizeDedupKey(text)
                        if (seen.add(key)) out += ArticleBlock.Heading(text)
                    }
                }
                "figure" -> {
                    // Keep only inline article images from `<figure>`, skipping captions/credits.
                    child.first("img")?.let { imageOf(it, baseUrl)?.let { img -> out += img } }
                }
                "img" -> imageOf(child, baseUrl)?.let { out += it }
                "div" -> {
                    if (isLeafProseDiv(child)) {
                        emitProseElement(child, out, seen, insideMain)
                    } else {
                        collectBlocks(child, baseUrl, out, seen, insideMain)
                    }
                }
                else -> collectBlocks(child, baseUrl, out, seen, insideMain)
            }
        }
    }

    private fun emitProseElement(
        el: HtmlElement,
        out: MutableList<ArticleBlock>,
        seen: MutableSet<String>,
        insideMain: Boolean,
    ) {
        val segments = el.textSegmentsByDoubleBr()
        for (segment in segments) {
            if (ArticleBoilerplate.isKeepableParagraph(segment, insideMain)) {
                addUniqueParagraph(segment, out, seen)
            }
        }
    }

    private fun addUniqueParagraph(
        text: String,
        out: MutableList<ArticleBlock>,
        seen: MutableSet<String>,
    ) {
        val key = normalizeDedupKey(text)
        if (key.isNotEmpty() && seen.add(key)) {
            out += ArticleBlock.Paragraph(text)
        }
    }

    private fun isLeafProseDiv(el: HtmlElement): Boolean {
        var hasText = false
        for (child in el.children) {
            if (child is HtmlElement) {
                if (child.tag in BLOCK_CHILD_TAGS) return false
                if (child.tag == "img") return false
            } else if (child is HtmlText && child.text.any { !it.isWhitespace() }) {
                hasText = true
            }
        }
        if (!hasText) {
            // Check inline children for text (e.g. `<div><span>...</span></div>`).
            val txt = el.textContent()
            if (ArticleBoilerplate.weightedLength(txt) < MIN_LEAF_DIV_WEIGHTED) return false
        }
        val text = el.textContent()
        if (ArticleBoilerplate.weightedLength(text) < MIN_LEAF_DIV_WEIGHTED) return false
        val linkLen = el.findAll("a").sumOf { it.textContent().length }
        return text.isNotEmpty() && linkLen.toDouble() / text.length < 0.35
    }

    private fun hasDescendantTag(
        el: HtmlElement,
        tag: String,
    ): Boolean = el.first(tag) != null

    /**
     * Compares DOM extraction against JSON-LD and SSR hydration candidates,
     * preferring DOM when it has comparable clean coverage (to retain headings
     * and inline images) and switching to structured data when DOM is empty,
     * truncated, or off-topic.
     */
    private fun pickBestBlocks(
        domBlocks: List<ArticleBlock>,
        jsonLdBlocks: List<ArticleBlock>?,
        hydrationBlocks: List<ArticleBlock>?,
        titleWords: Set<String>,
    ): List<ArticleBlock> {
        val structured =
            listOfNotNull(
                jsonLdBlocks?.takeIf { it.isNotEmpty() },
                hydrationBlocks?.takeIf { it.isNotEmpty() },
            ).maxByOrNull { cand ->
                val chars = weightedBlocksChars(cand)
                val ov = blocksTitleOverlap(cand, titleWords)
                chars * (1.0 + ov)
            } ?: return domBlocks

        val domParagraphs = domBlocks.count { it is ArticleBlock.Paragraph }
        val domChars = weightedBlocksChars(domBlocks)
        val scChars = weightedBlocksChars(structured)
        if (scChars == 0) return domBlocks
        if (domParagraphs == 0 && domChars == 0) return structured

        val domOv = blocksTitleOverlap(domBlocks, titleWords)
        val scOv = blocksTitleOverlap(structured, titleWords)

        // 1. DOM produced no paragraphs (e.g. only a heading or image) while structured has prose/headings.
        if (domParagraphs == 0 && scChars >= domChars + 100) return structured
        // 2. DOM is a short stub while structured carries a fuller article.
        if (domChars < 300 && scChars >= domChars + 150) return structured
        // 3. DOM extracted off-topic chrome (footer/sidebar) while structured matches the headline.
        if (titleWords.size >= 3 && domOv < 0.12 && scOv >= 0.25 && scChars >= 250) return structured
        // 4. Structured data carries substantially more clean prose (e.g. truncated DOM).
        if (scChars >= (domChars * 1.35).toInt() && scChars - domChars >= 350 && scOv >= domOv - 0.1) {
            return structured
        }
        return domBlocks
    }

    private fun trimTrailingPromos(blocks: List<ArticleBlock>): List<ArticleBlock> {
        if (blocks.size <= 2) return blocks
        var end = blocks.size
        while (end > 2) {
            val last = blocks[end - 1]
            if (last is ArticleBlock.Paragraph && isTrailingPromo(last.text)) {
                end--
            } else {
                break
            }
        }
        return if (end == blocks.size) blocks else blocks.subList(0, end)
    }

    private fun isTrailingPromo(text: String): Boolean {
        val lower = text.trim().lowercase()
        if (lower.length > 360) return false
        return TRAILING_PROMO_PATTERNS.any { lower.contains(it) }
    }

    private fun weightedBlocksChars(blocks: List<ArticleBlock>): Int =
        blocks.sumOf { block ->
            when (block) {
                is ArticleBlock.Paragraph -> ArticleBoilerplate.weightedLength(block.text)
                is ArticleBlock.Heading -> ArticleBoilerplate.weightedLength(block.text)
                is ArticleBlock.Image -> 0
            }
        }

    private fun blocksTitleOverlap(
        blocks: List<ArticleBlock>,
        titleWords: Set<String>,
    ): Double {
        if (titleWords.isEmpty() || blocks.isEmpty()) return 0.0
        val bodyText =
            buildString {
                for (b in blocks) {
                    when (b) {
                        is ArticleBlock.Paragraph -> {
                            append(b.text)
                            append(' ')
                        }
                        is ArticleBlock.Heading -> {
                            append(b.text)
                            append(' ')
                        }
                        is ArticleBlock.Image -> Unit
                    }
                }
            }
        return StructuredArticleExtractor.overlapRatio(
            titleWords,
            StructuredArticleExtractor.titleWordSet(bodyText),
        )
    }

    private fun blockTextKey(block: ArticleBlock): String? =
        when (block) {
            is ArticleBlock.Paragraph -> normalizeDedupKey(block.text)
            is ArticleBlock.Heading -> normalizeDedupKey(block.text)
            is ArticleBlock.Image -> null
        }

    private fun normalizeDedupKey(text: String): String {
        val sb = StringBuilder(text.length)
        var prevSpace = false
        for (i in 0 until text.length) {
            val c = text[i]
            if (c.isWhitespace()) {
                if (sb.isNotEmpty()) prevSpace = true
            } else {
                if (prevSpace) {
                    sb.append(' ')
                    prevSpace = false
                }
                sb.append(c.lowercaseChar())
            }
        }
        return sb.toString()
    }

    private fun collapsedWeightedLength(text: String): Int {
        var len = 0
        var cjkExtra = 0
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
                if (ArticleBoilerplate.isCjkChar(c)) cjkExtra++
            }
        }
        return len + (cjkExtra * 3) / 2
    }

    private fun imageOf(
        img: HtmlElement,
        baseUrl: String,
    ): ArticleBlock.Image? {
        val raw = img.attr("src") ?: img.attr("data-src") ?: img.attr("data-lazy-src") ?: return null
        if (raw.startsWith("data:") || raw.contains("pixel") || raw.contains("tracker")) return null
        val resolved = resolveUrl(baseUrl, raw) ?: return null
        return ArticleBlock.Image(resolved, img.attr("alt")?.takeIf { it.isNotBlank() })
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

    private val ZERO_STATS = SubtreeStats(0, 0, 0.0, 0, false)
    private val FAST_SKIP_TAGS =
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
            "figcaption",
            "dialog",
        )
    private val EXPANDABLE_PARENT_TAGS = setOf("article", "main", "section", "div")

    private const val MAX_TOP_CANDIDATES = 8
    private const val MIN_SCORED_P_WEIGHTED = 30
    private const val MIN_LEAF_DIV_WEIGHTED = 45
}
