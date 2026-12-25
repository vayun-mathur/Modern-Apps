package com.vayunmathur.news.domain

/** Minimal HTML element node built by [HtmlDom]; text children are [HtmlText]. */
sealed interface HtmlNode

/** Text leaf node inside an [HtmlElement]. */
data class HtmlText(
    val text: String,
) : HtmlNode

/** Element node with lowercase [tag], decoded [attrs], and ordered [children]. */
data class HtmlElement(
    val tag: String,
    val attrs: Map<String, String> = emptyMap(),
    val children: List<HtmlNode> = emptyList(),
) : HtmlNode {
    /**
     * All descendant text, entity-decoded and whitespace-collapsed without
     * compiling Regex per call. Inserts spaces only at actual text whitespace
     * or block-element boundaries — never between an inline tag (`<a>`, `<em>`,
     * `<b>`, `<span>`) and adjacent punctuation or suffixes (`'s`, `,`, `.`).
     */
    fun textContent(): String {
        val sb = StringBuilder()
        var pendingSpace = false

        fun appendCollapsed(text: String) {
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
        }

        fun walk(node: HtmlNode) {
            when (node) {
                is HtmlText -> appendCollapsed(node.text)
                is HtmlElement -> {
                    val isBlock = node.tag in BLOCK_BOUNDARY_TAGS
                    if (isBlock && sb.isNotEmpty()) pendingSpace = true
                    if (node.tag == "br") {
                        if (sb.isNotEmpty()) pendingSpace = true
                        return
                    }
                    for (child in node.children) walk(child)
                    if (isBlock && sb.isNotEmpty()) pendingSpace = true
                }
            }
        }
        walk(this)
        return sb.toString()
    }

    /**
     * Splits text inside this element on double `<br>` breaks (`<br><br>`),
     * returning one trimmed paragraph string per break-separated segment.
     */
    fun textSegmentsByDoubleBr(): List<String> {
        val segments = mutableListOf<String>()
        val sb = StringBuilder()
        var pendingSpace = false
        var consecutiveBr = 0

        fun flush() {
            val s = sb.toString().trim()
            if (s.isNotEmpty()) segments += s
            sb.setLength(0)
            pendingSpace = false
        }

        fun appendCollapsed(text: String) {
            var sawNonSpace = false
            for (i in 0 until text.length) {
                val c = text[i]
                if (c.isWhitespace()) {
                    if (sb.isNotEmpty()) pendingSpace = true
                } else {
                    sawNonSpace = true
                    if (pendingSpace) {
                        sb.append(' ')
                        pendingSpace = false
                    }
                    sb.append(c)
                }
            }
            if (sawNonSpace) consecutiveBr = 0
        }

        fun walk(node: HtmlNode) {
            when (node) {
                is HtmlText -> appendCollapsed(node.text)
                is HtmlElement -> {
                    if (node.tag == "br") {
                        consecutiveBr++
                        if (consecutiveBr >= 2) {
                            flush()
                        } else if (sb.isNotEmpty()) {
                            pendingSpace = true
                        }
                        return
                    }
                    val isBlock = node.tag in BLOCK_BOUNDARY_TAGS
                    if (isBlock && sb.isNotEmpty()) pendingSpace = true
                    for (child in node.children) walk(child)
                    if (isBlock && sb.isNotEmpty()) pendingSpace = true
                }
            }
        }
        walk(this)
        flush()
        return segments
    }

    fun findAll(tag: String): List<HtmlElement> {
        val out = mutableListOf<HtmlElement>()

        fun walk(node: HtmlNode) {
            if (node is HtmlElement) {
                if (node.tag == tag) out += node
                for (child in node.children) walk(child)
            }
        }
        for (child in children) walk(child)
        return out
    }

    fun first(tag: String): HtmlElement? {
        fun walk(node: HtmlNode): HtmlElement? {
            if (node is HtmlElement) {
                if (node.tag == tag) return node
                for (child in node.children) {
                    walk(child)?.let { return it }
                }
            }
            return null
        }
        for (child in children) {
            walk(child)?.let { return it }
        }
        return null
    }

    fun attr(name: String): String? = attrs[name.lowercase()]

    companion object {
        private val BLOCK_BOUNDARY_TAGS =
            setOf(
                "address",
                "article",
                "aside",
                "blockquote",
                "br",
                "dd",
                "details",
                "dialog",
                "div",
                "dl",
                "dt",
                "fieldset",
                "figcaption",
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
                "hgroup",
                "hr",
                "li",
                "main",
                "nav",
                "ol",
                "p",
                "pre",
                "section",
                "summary",
                "table",
                "td",
                "th",
                "tr",
                "ul",
            )
    }
}

/**
 * Tolerant stack parser for real-world article HTML: handles void elements,
 * raw-text elements (script/style dropped), comments, doctypes, HTML5 implicit
 * `<p>` / `<li>` auto-closing on block boundaries, and unclosed tags. Never throws.
 */
object HtmlDom {
    private val voidTags =
        setOf(
            "area",
            "base",
            "br",
            "col",
            "embed",
            "hr",
            "img",
            "input",
            "link",
            "meta",
            "param",
            "source",
            "track",
            "wbr",
        )
    private val dropTags = setOf("script", "style", "noscript", "template", "svg")

    /** HTML5 block tags that implicitly close an open `<p>` ancestor on open. */
    private val pClosingTags =
        setOf(
            "address",
            "article",
            "aside",
            "blockquote",
            "dd",
            "details",
            "dialog",
            "div",
            "dl",
            "dt",
            "fieldset",
            "figcaption",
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
            "hgroup",
            "hr",
            "li",
            "main",
            "nav",
            "ol",
            "p",
            "pre",
            "section",
            "table",
            "ul",
        )

    fun parse(html: String): HtmlElement {
        val root = Builder("root")
        val stack = ArrayDeque<Builder>()
        stack.addLast(root)
        var i = 0
        while (i < html.length) {
            val lt = html.indexOf('<', i)
            if (lt < 0) {
                stack.last().children += HtmlText(decode(html.substring(i)))
                break
            }
            if (lt > i) stack.last().children += HtmlText(decode(html.substring(i, lt)))
            i = if (html.startsWith("<!--", lt)) skipComment(html, lt) else handleTag(html, lt, stack)
            if (i < 0) break
        }
        while (stack.size > 1) {
            val done = stack.removeLast()
            stack.last().children += done.build()
        }
        return root.build()
    }

    private fun skipComment(
        html: String,
        lt: Int,
    ): Int {
        val end = html.indexOf("-->", lt + 4)
        return if (end < 0) html.length else end + 3
    }

    /** Handles one tag at [lt]; returns the next scan index, or -1 to stop. */
    private fun handleTag(
        html: String,
        lt: Int,
        stack: ArrayDeque<Builder>,
    ): Int {
        val gt = findTagEnd(html, lt)
        if (gt < 0) return -1
        val rawTag = html.substring(lt + 1, gt).trim()
        val next = gt + 1
        if (rawTag.isEmpty() || rawTag.startsWith("!") || rawTag.startsWith("?")) return next
        if (rawTag.startsWith("/")) {
            closeTag(rawTag, stack)
            return next
        }
        val selfClosing = rawTag.endsWith("/")
        val tagBody = if (selfClosing) rawTag.dropLast(1).trim() else rawTag
        val name = extractTagName(tagBody)
        if (name.isEmpty()) return next
        if (name in dropTags) return skipDroppedElement(html, name, next, selfClosing)
        autoCloseImplicitParents(name, stack)
        pushElement(Builder(name, parseAttrs(tagBody.substring(name.length))), selfClosing, stack)
        return next
    }

    /** Enforces HTML5 implicit closing of `<p>` on block tags and `<li>` on sibling `<li>`. */
    private fun autoCloseImplicitParents(
        openingTag: String,
        stack: ArrayDeque<Builder>,
    ) {
        if (openingTag in pClosingTags && stack.size > 1 && stack.last().tag == "p") {
            val done = stack.removeLast()
            stack.last().children += done.build()
        }
        if (openingTag == "li" && stack.size > 1 && stack.last().tag == "li") {
            val done = stack.removeLast()
            stack.last().children += done.build()
        }
    }

    private fun extractTagName(tagBody: String): String {
        val nameEnd =
            tagBody
                .indexOfFirst { it.isWhitespace() || it == '/' }
                .let { if (it < 0) tagBody.length else it }
        return tagBody.substring(0, nameEnd).lowercase()
    }

    private fun skipDroppedElement(
        html: String,
        name: String,
        afterOpen: Int,
        selfClosing: Boolean,
    ): Int {
        if (selfClosing) return afterOpen
        val close = html.indexOf("</$name", afterOpen, ignoreCase = true)
        return if (close < 0) html.length else close
    }

    private fun pushElement(
        builder: Builder,
        selfClosing: Boolean,
        stack: ArrayDeque<Builder>,
    ) {
        if (selfClosing || builder.tag in voidTags || stack.size >= MAX_DOM_DEPTH) {
            stack.last().children += builder.build()
        } else {
            stack.addLast(builder)
        }
    }

    private fun closeTag(
        rawTag: String,
        stack: ArrayDeque<Builder>,
    ) {
        val trimmed = rawTag.substring(1).trim()
        val nameEnd = trimmed.indexOfFirst { it.isWhitespace() || it == '/' }.let { if (it < 0) trimmed.length else it }
        val name = trimmed.substring(0, nameEnd).lowercase()
        val idx = stack.indexOfLast { it.tag == name }
        if (idx > 0) {
            while (stack.size > idx) {
                val done = stack.removeLast()
                stack.last().children += done.build()
            }
        }
    }

    private fun findTagEnd(
        html: String,
        lt: Int,
    ): Int {
        var quote: Char? = null
        var quoteStart = -1
        var j = lt + 1
        while (j < html.length) {
            val c = html[j]
            if (quote != null) {
                if (c == quote) {
                    quote = null
                } else if (c == '<') {
                    // Malformed markup: an attribute quote that never
                    // closes flips quote parity, so every following tag gets
                    // swallowed as attribute text. End the tag before '<'
                    // and resync on the new tag.
                    return j - 1
                } else if (j - quoteStart > MAX_QUOTE_SCAN) {
                    quote = null
                }
            } else if (c == '"' || c == '\'') {
                quote = c
                quoteStart = j
            } else if (c == '>') {
                return j
            }
            j++
        }
        return -1
    }

    /** Chars an attribute quote may span before it is treated as malformed. */
    private const val MAX_QUOTE_SCAN = 4096

    private val ATTR_REGEX = Regex("""([a-zA-Z_:][-\w:.]*)\s*(?:=\s*("[^"]*"|'[^']*'|[^\s"'/>]+))?""")

    private fun parseAttrs(text: String): Map<String, String> {
        if (text.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (m in ATTR_REGEX.findAll(text)) {
            val value = m.groupValues[2].trim('"', '\'')
            out[m.groupValues[1].lowercase()] = decode(value)
        }
        return out
    }

    internal fun decode(text: String): String = HtmlEntities.decode(text, decodeDoubleTypography = true)

    private const val MAX_DOM_DEPTH = 256

    private class Builder(
        val tag: String,
        val attrs: Map<String, String> = emptyMap(),
    ) {
        val children = mutableListOf<HtmlNode>()

        fun build() = HtmlElement(tag, attrs, children.toList())
    }
}
