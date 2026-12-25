package com.vayunmathur.news.domain

/**
 * Pure chrome-container and boilerplate-paragraph classification for
 * [ArticleExtractor] and [StructuredArticleExtractor].
 *
 * Uses token-boundary class/id matching and positive article-body protection
 * so wrappers like `itemprop="articleBody" class="subscriber-premium"` or
 * `<p class="paywall">` are never silently discarded, while cookie modals,
 * notification dialogs, teaser rails, and legal footers are cleanly stripped.
 */
internal object ArticleBoilerplate {
    private val CHROME_TAGS =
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
            "menu",
            "iframe",
        )

    private val CHROME_ROLES =
        setOf(
            "navigation",
            "banner",
            "contentinfo",
            "complementary",
            "dialog",
            "alertdialog",
            "search",
            "menubar",
            "menu",
            "toolbar",
        )

    /** Tokens in class/id that unconditionally mark non-article UI chrome. */
    private val HARD_CHROME_TOKENS =
        setOf(
            "nav",
            "navbar",
            "navigation",
            "footer",
            "masthead",
            "breadcrumb",
            "breadcrumbs",
            "pagination",
            "pager",
            "toolbar",
            "comment",
            "comments",
            "disqus",
            "outbrain",
            "mgid",
            "revcontent",
            "cookie",
            "cookies",
            "consent",
            "gdpr",
            "onetrust",
            "didomi",
            "tooltip",
            "dialog",
            "modal",
            "popup",
            "abswitch",
            "inarticlegames",
            "authorbio",
            "sharedaddy",
            "recirculation",
            "aboutsec",
            "aboutbox",
            "siteabout",
            "prompttoaccept",
        )

    /**
     * Tokens that mark chrome widgets unless the subtree carries substantial
     * low-link prose (handles layout wrappers such as `layout--sidebar` or
     * `aus_article-inline-paywall`).
     */
    private val SOFT_CHROME_TOKENS =
        setOf(
            "menu",
            "sidebar",
            "header",
            "advert",
            "advertisement",
            "adslot",
            "adbox",
            "adwrap",
            "promo",
            "promotion",
            "related",
            "recommend",
            "recommended",
            "recommendations",
            "mostread",
            "trending",
            "share",
            "sharing",
            "social",
            "newsletter",
            "paywall",
            "subscribe",
            "signup",
            "taboola",
            "teaser",
            "teasers",
            "wall",
            "prompt",
            "overlay",
            "deprecated",
            "notification",
            "readmore",
            "games",
        )

    /** Tokens that signal a teaser/summary card inside a feed rather than the main article. */
    private val TEASER_TOKENS =
        setOf(
            "teaser",
            "teasers",
            "card",
            "cards",
            "newsbox",
            "storycard",
            "cardsummary",
            "commentcard",
        )

    /** Whole-article body containers (expanding above these pulls in page chrome/modals). */
    private val WHOLE_BODY_MARKERS =
        listOf(
            "article-body",
            "article_body",
            "articlebody",
            "story-body",
            "story_body",
            "storybody",
            "entry-content",
            "entry_content",
            "post-content",
            "post_content",
            "article-content",
            "article_content",
            "article__body",
            "article__content",
            "news-txt",
            "newsfull_text",
            "article-blocks",
            "body-copy",
        )

    /** Per-paragraph / block-level markers inside a multi-block article body. */
    private val BLOCK_BODY_MARKERS =
        listOf(
            "paragraph-content",
            "text-block",
            "subscriber-preview",
            "subscriber-only",
        )

    /** Strong positive article-body signals on class, id, itemprop, or data-testid. */
    private val POSITIVE_BODY_MARKERS = WHOLE_BODY_MARKERS + BLOCK_BODY_MARKERS

    /** Paragraph prefixes that unambiguously introduce non-article promos/links. */
    private val DROP_PREFIXES =
        listOf(
            "also read:",
            "also read ",
            "read also:",
            "read more:",
            "read more ",
            "read next:",
            "baca juga:",
            "baca juga ",
            "lire aussi ",
            "related:",
            "related stories:",
            "see also:",
            "more:",
            "follow us",
            "follow bbc",
            "share this",
            "click here",
            "sign up for",
            "subscribe to",
            "advertisement",
            "sponsored",
            "copyright ",
            "© ",
            "to embed this piece of audio",
            "need help? click",
            "stay updated with",
            "join our channel",
        )

    /** Substrings anywhere in a paragraph that are unambiguously wall/consent/legal boilerplate. */
    private val BOILERPLATE_PHRASES =
        listOf(
            // Paywall / meter walls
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
            "already a subscriber",
            "support our journalism",
            "support our local, nonprofit newsroom",
            "start your free trial",
            "create a free account",
            "sign in to continue",
            "log in to continue",
            "get full access to premium articles",
            "offer includes standard digital access",
            "receive our daily email newsletters",
            "enter your email below",
            // Cookie / consent / legal walls (multilingual)
            "we use cookies",
            "this site uses cookies",
            "accept all cookies",
            "manage cookies",
            "cookie policy",
            "cookie di profilazione",
            "condizioni generali di servizio",
            "informativa privacy",
            "by continuing, you agree to our terms",
            "by submitting your information you agree to the terms",
            "please click 'allow and continue'",
            "allow and continue",
            "please enable javascript",
            "javascript is disabled",
            "disable your ad blocker",
            "disable your adblocker",
            "all rights reserved",
            "© copyright",
            "for the purpose of training artificial intelligence",
            "please follow our community guidelines",
            "send your story ideas to us",
            "by emailing [email protected]",
            "vill du tillåta notiser",
            "bli meddelad när något nytt publiceras",
            "hitta ditt personliga flöde",
            "ご利用には会員登録が必要です",
            "会員の方のみご利用いただけます",
            "무단전재",
            "재배포 금지",
            "всі права захищені",
            "використання будь-яких матеріалів",
            "zorunlu çerezler dışındaki",
            "sitemizde çerezlerle kişisel verileriniz",
            "read all the breaking news",
            "get latest english news",
            "abonneer je hier",
            "probeabo",
            "zum sonderpreis",
            // Script/code leaks
            "adsbygoogle",
            "window.__",
            "document.getelementbyid",
        )

    private const val PROSE_RESCUE_MIN_CHARS = 600
    private const val PROSE_RESCUE_MAX_LINK_RATIO = 0.35
    private const val LINK_BLOCK_MAX_CHARS = 600
    private const val LINK_BLOCK_MIN_RATIO = 0.70
    private const val MIN_MAIN_PARAGRAPH_CHARS = 25
    private const val MIN_FALLBACK_PARAGRAPH_CHARS = 40
    private const val MIN_CJK_MAIN_PARAGRAPH_CHARS = 15
    private const val MIN_CJK_FALLBACK_PARAGRAPH_CHARS = 25

    fun isWholeArticleBodyContainer(el: HtmlElement): Boolean {
        val itemprop = el.attr("itemprop")?.lowercase()
        if (itemprop == "articlebody" || itemprop == "mainentity") return true
        val testId = el.attr("data-testid")?.lowercase()
        if (testId == "article-body" || testId == "story-body") return true
        val id = el.attr("id")?.lowercase().orEmpty()
        val cls = el.attr("class")?.lowercase().orEmpty()
        val combined = "$id $cls"
        return WHOLE_BODY_MARKERS.any { combined.contains(it) }
    }

    fun isPositiveArticleBody(el: HtmlElement): Boolean {
        if (isWholeArticleBodyContainer(el)) return true
        val component = el.attr("data-component")?.lowercase()
        if (component == "text-block") return true
        val id = el.attr("id")?.lowercase().orEmpty()
        val cls = el.attr("class")?.lowercase().orEmpty()
        val combined = "$id $cls"
        return BLOCK_BODY_MARKERS.any { combined.contains(it) }
    }

    fun isTeaserCard(el: HtmlElement): Boolean {
        if (isPositiveArticleBody(el)) return false
        val tokens = hintTokens(el)
        return tokens.any { it in TEASER_TOKENS }
    }

    private val NEVER_CLASS_CHROME_TAGS = setOf("root", "html", "body", "main")

    private val LAYOUT_RESCUABLE_HARD_TOKENS =
        setOf("nav", "footer", "comment", "comments", "modal", "dialog", "popup")

    private const val HARD_PROSE_RESCUE_MIN_CHARS = 1200
    private const val HARD_PROSE_RESCUE_MAX_LINK_RATIO = 0.30
    private const val STREAMING_SSR_RESCUE_CHARS = 400

    fun isStreamingSsrBoundary(el: HtmlElement): Boolean {
        val id = el.attr("id") ?: return false
        return id.length >= 3 && id[0] == 'S' && id[1] == ':' && id[2].isDigit()
    }

    fun isExplicitlyHidden(el: HtmlElement): Boolean {
        if (el.attr("aria-hidden")?.equals("true", ignoreCase = true) == true) return true
        // Metered CMSes (e.g. TownNews/Blox `subscriber-only`) place real body
        // paragraphs in a `display:none` div directly inside `articleBody`.
        if (isPositiveArticleBody(el)) return false
        val style =
            el
                .attr("style")
                ?.lowercase()
                ?.replace(" ", "")
                .orEmpty()
        if ("display:none" in style || "visibility:hidden" in style) return true
        val tokens = hintTokens(el)
        return "hidden" in tokens && ("modal" in tokens || "dialog" in tokens || "popup" in tokens)
    }

    fun isHiddenElement(
        el: HtmlElement,
        precomputedTextLen: Int = -1,
    ): Boolean {
        if (isExplicitlyHidden(el)) return true
        if ("hidden" in el.attrs) {
            // Next.js App Router / React 18 Streaming SSR renders entire article
            // bodies inside `<div hidden id="S:...">` Suspense chunks.
            if (isStreamingSsrBoundary(el)) return false
            if (el.tag == "div") {
                val len = if (precomputedTextLen >= 0) precomputedTextLen else el.textContent().length
                if (len >= STREAMING_SSR_RESCUE_CHARS) return false
            }
            return true
        }
        return false
    }

    /**
     * Returns true when [element] should be skipped as non-article chrome.
     * Uses precomputed [textLen] and [linkTextLen] when called from bottom-up
     * scoring, or computes them lazily when called during block collection.
     */
    fun isChrome(
        element: HtmlElement,
        precomputedTextLen: Int = -1,
        precomputedLinkLen: Int = -1,
    ): Boolean {
        if (element.tag in CHROME_TAGS) return true
        val role = element.attr("role")?.lowercase()
        if (role != null && role in CHROME_ROLES) return true
        val component = element.attr("data-component")?.lowercase()
        if (component == "byline-block" || component == "tag-list" || component == "links-block") return true
        if (isHiddenElement(element, precomputedTextLen)) return true
        if (element.tag in NEVER_CLASS_CHROME_TAGS) return false

        // Individual <p> elements inside an article frequently carry metered
        // classes like `class="paywall"` (e.g. Aftenposten). Never discard a
        // <p> purely on soft paywall/subscriber class hints; paragraph text
        // filtering handles actual wall messages.
        val tokens = hintTokens(element)
        if (element.tag == "p") {
            return tokens.any { it in HARD_CHROME_TOKENS }
        }

        val isPositive = isPositiveArticleBody(element)
        val hardMatches = tokens.filter { it in HARD_CHROME_TOKENS }
        val hasHard = hardMatches.isNotEmpty()
        val hasSoft = !isPositive && tokens.any { it in SOFT_CHROME_TOKENS }

        if (hasHard && !isPositive) {
            val allRescuable = hardMatches.all { it in LAYOUT_RESCUABLE_HARD_TOKENS }
            if (allRescuable) {
                val textLen = if (precomputedTextLen >= 0) precomputedTextLen else element.textContent().length
                if (textLen > HARD_PROSE_RESCUE_MIN_CHARS) {
                    val linkLen =
                        if (precomputedLinkLen >= 0) {
                            precomputedLinkLen
                        } else {
                            element.findAll("a").sumOf { it.textContent().length }
                        }
                    if (linkLen.toDouble() / textLen < HARD_PROSE_RESCUE_MAX_LINK_RATIO) return false
                }
            }
            return true
        }
        if (hasSoft) {
            val textLen = if (precomputedTextLen >= 0) precomputedTextLen else element.textContent().length
            if (textLen > PROSE_RESCUE_MIN_CHARS) {
                val linkLen =
                    if (precomputedLinkLen >= 0) {
                        precomputedLinkLen
                    } else {
                        element.findAll("a").sumOf { it.textContent().length }
                    }
                if (linkLen.toDouble() / textLen < PROSE_RESCUE_MAX_LINK_RATIO) return false
            }
            return true
        }

        if (element.tag == "ul" || element.tag == "div") {
            val textLen = if (precomputedTextLen >= 0) precomputedTextLen else element.textContent().length
            if (textLen > 0 && textLen < LINK_BLOCK_MAX_CHARS) {
                val linkLen =
                    if (precomputedLinkLen >= 0) {
                        precomputedLinkLen
                    } else {
                        element.findAll("a").sumOf { it.textContent().length }
                    }
                if (linkLen.toDouble() / textLen > LINK_BLOCK_MIN_RATIO) return true
            }
        }
        return false
    }

    /**
     * Returns true when [text] is clean article prose worth keeping as a
     * paragraph. [insideMain] relaxes the length threshold for short valid
     * sentences inside the confirmed main article body.
     */
    fun isKeepableParagraph(
        text: String,
        insideMain: Boolean = true,
    ): Boolean {
        val trimmed = text.trim()
        val isCjk = isCjkDominant(trimmed)
        val minLen =
            when {
                isCjk && insideMain -> MIN_CJK_MAIN_PARAGRAPH_CHARS
                isCjk -> MIN_CJK_FALLBACK_PARAGRAPH_CHARS
                insideMain -> MIN_MAIN_PARAGRAPH_CHARS
                else -> MIN_FALLBACK_PARAGRAPH_CHARS
            }
        if (trimmed.length < minLen) return false
        if (!isCjk && insideMain && trimmed.length < MIN_FALLBACK_PARAGRAPH_CHARS) {
            // Short Latin/Cyrillic paragraphs must look like a real sentence, not a bare label/byline.
            val last = trimmed.last()
            val endsSentence =
                last == '.' || last == '!' || last == '?' || last == '"' || last == '\u201D' || last == '»'
            val wordCount = trimmed.count { it == ' ' } + 1
            if (!endsSentence || wordCount < 4) return false
        }
        if (isBoilerplateText(trimmed)) return false
        return true
    }

    fun isBoilerplateText(text: String): Boolean {
        val trimmed = text.trim()
        if ((trimmed.startsWith("{") || trimmed.startsWith("[{")) && trimmed.contains("\":")) return true
        val lower = trimmed.lowercase()
        if (DROP_PREFIXES.any { lower.startsWith(it) }) return true
        if (BOILERPLATE_PHRASES.any { lower.contains(it) }) return true
        // Standalone "Read more / Sign up / Newsletter" short promo sentences (< 160 chars)
        if (lower.length < 160) {
            if (lower.contains("sign up for our") || lower.contains("subscribe to our")) return true
            if (lower.contains("follow us on ") || lower.contains("download our app")) return true
            if (lower.contains("click here to ")) return true
            if (lower.contains("in your inbox")) return true
            if (lower.startsWith("read more ") || lower.endsWith(" read more")) return true
        }
        return false
    }

    /** True when at least 25% of letters in [text] are CJK / Hangul / Kana. */
    fun isCjkDominant(text: String): Boolean {
        var cjk = 0
        var letters = 0
        for (i in 0 until text.length) {
            val c = text[i]
            if (isCjkChar(c)) {
                cjk++
                letters++
            } else if (c.isLetter()) {
                letters++
            }
        }
        return letters > 0 && cjk * 4 >= letters
    }

    fun isCjkChar(c: Char): Boolean {
        val code = c.code
        return code in 0x3040..0x30FF ||
            // Hiragana & Katakana
            code in 0x4E00..0x9FFF ||
            // CJK Unified Ideographs
            code in 0x3400..0x4DBF ||
            // CJK Extension A
            code in 0xAC00..0xD7AF // Hangul Syllables
    }

    /** CJK-aware effective length (each CJK ideograph counts as ~2.5 Latin chars). */
    fun weightedLength(text: String): Int {
        var total = 0
        var cjkExtra = 0
        for (i in 0 until text.length) {
            total++
            if (isCjkChar(text[i])) cjkExtra++
        }
        return total + (cjkExtra * 3) / 2
    }

    /**
     * Splits class + id values into lowercase tokens on punctuation and
     * camelCase boundaries, plus compound tokens (`in-article-games` ->
     * `in`, `article`, `games`, `inarticlegames`).
     */
    internal fun hintTokens(element: HtmlElement): Set<String> {
        val rawClass = element.attr("class")
        val rawId = element.attr("id")
        if (rawClass.isNullOrBlank() && rawId.isNullOrBlank()) return emptySet()
        val out = HashSet<String>(8)
        if (!rawClass.isNullOrBlank()) tokenizeAttr(rawClass, out)
        if (!rawId.isNullOrBlank()) tokenizeAttr(rawId, out)
        return out
    }

    private fun tokenizeAttr(
        raw: String,
        out: MutableSet<String>,
    ) {
        val word = StringBuilder()
        val compound = StringBuilder()
        var prevLower = false
        for (i in 0 until raw.length) {
            val c = raw[i]
            if (c.isWhitespace()) {
                flushToken(word, out)
                flushToken(compound, out)
                prevLower = false
            } else if (c.isLetterOrDigit()) {
                if (c.isUpperCase() && prevLower) {
                    flushToken(word, out)
                }
                val lc = c.lowercaseChar()
                word.append(lc)
                compound.append(lc)
                prevLower = c.isLowerCase()
            } else {
                flushToken(word, out)
                prevLower = false
            }
        }
        flushToken(word, out)
        flushToken(compound, out)
    }

    private fun flushToken(
        sb: StringBuilder,
        out: MutableSet<String>,
    ) {
        if (sb.isNotEmpty()) {
            out += sb.toString()
            sb.setLength(0)
        }
    }
}
