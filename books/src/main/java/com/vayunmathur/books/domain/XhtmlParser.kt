package com.vayunmathur.books.domain

/** Inline styled text run within an EPUB [ContentBlock]. */
data class StyledRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val monospace: Boolean = false,
)

/** Reflowable structured block parsed from an EPUB XHTML chapter document. */
sealed interface ContentBlock {
    /** Section heading (`h1`..`h6`). */
    data class Heading(
        val level: Int,
        val runs: List<StyledRun>,
    ) : ContentBlock

    /** Body paragraph with inline emphasis runs. */
    data class Paragraph(
        val runs: List<StyledRun>,
    ) : ContentBlock

    /** Indented quotation block (`blockquote`). */
    data class Blockquote(
        val runs: List<StyledRun>,
    ) : ContentBlock

    /** Ordered or unordered list item (`li`). */
    data class ListItem(
        val ordered: Boolean,
        val index: Int,
        val runs: List<StyledRun>,
    ) : ContentBlock

    /** Embedded chapter image with archive-relative resolved path. */
    data class Image(
        val resolvedPath: String,
        val altText: String = "",
    ) : ContentBlock

    /** Horizontal thematic divider (`hr`). */
    data object Divider : ContentBlock

    /** Plain concatenated text of this block, used for full-text search and highlight excerpts. */
    fun plainText(): String =
        when (this) {
            is Heading -> runs.joinToString("") { it.text }
            is Paragraph -> runs.joinToString("") { it.text }
            is Blockquote -> runs.joinToString("") { it.text }
            is ListItem -> runs.joinToString("") { it.text }
            is Image -> altText
            Divider -> ""
        }
}

/**
 * Pure-Kotlin XHTML-to-[ContentBlock] extractor for EPUB2 and EPUB3 chapter files.
 *
 * Skips `<head>`, `<script>`, and `<style>`, preserves inline bold/italic/monospace spans,
 * resolves embedded image paths safely against the chapter directory via [ZipSafety], and
 * never throws on malformed markup.
 */
object XhtmlParser {
    private val SKIP_TAGS = setOf("head", "script", "style", "noscript", "title")
    private val BLOCK_TAGS =
        setOf(
            "p",
            "div",
            "section",
            "article",
            "header",
            "footer",
            "aside",
            "main",
            "h1",
            "h2",
            "h3",
            "h4",
            "h5",
            "h6",
            "blockquote",
            "li",
            "pre",
            "figcaption",
            "dt",
            "dd",
        )

    /** Extracts ordered [ContentBlock]s from raw chapter [xhtml] rooted at [chapterBaseDir]. */
    fun parse(
        xhtml: String,
        chapterBaseDir: String = "",
    ): List<ContentBlock> {
        val state = ParseState(chapterBaseDir)
        var pos = 0
        val len = xhtml.length
        while (pos < len) {
            val lt = xhtml.indexOf('<', pos)
            if (lt < 0) {
                state.appendText(xhtml.substring(pos))
                break
            }
            if (lt > pos) state.appendText(xhtml.substring(pos, lt))
            pos = consumeMarkup(xhtml, lt, state)
        }
        state.flushCurrentBlock()
        return state.blocks
    }

    private fun consumeMarkup(
        xhtml: String,
        lt: Int,
        state: ParseState,
    ): Int {
        val len = xhtml.length
        if (xhtml.startsWith("<!--", lt)) {
            val end = xhtml.indexOf("-->", lt + 4)
            return if (end < 0) len else end + 3
        }
        if (xhtml.startsWith("<![CDATA[", lt)) {
            val end = xhtml.indexOf("]]>", lt + 9)
            val contentEnd = if (end < 0) len else end
            state.appendRawText(xhtml.substring(lt + 9, contentEnd))
            return if (end < 0) len else end + 3
        }
        if (xhtml.startsWith("<?", lt) || xhtml.startsWith("<!", lt)) {
            val gt = xhtml.indexOf('>', lt + 2)
            return if (gt < 0) len else gt + 1
        }
        val gt = findTagClose(xhtml, lt + 1)
        if (gt < 0) return len
        val tagBody = xhtml.substring(lt + 1, gt).trim()
        state.handleTag(tagBody)
        return gt + 1
    }

    private fun findTagClose(
        xhtml: String,
        start: Int,
    ): Int {
        var inSingle = false
        var inDouble = false
        for (i in start until xhtml.length) {
            when (xhtml[i]) {
                '\'' -> if (!inDouble) inSingle = !inSingle
                '"' -> if (!inSingle) inDouble = !inDouble
                '>' -> if (!inSingle && !inDouble) return i
            }
        }
        return -1
    }

    private class ParseState(
        private val chapterBaseDir: String,
    ) {
        val blocks = mutableListOf<ContentBlock>()
        private val currentRuns = mutableListOf<StyledRun>()
        private var skipDepth = 0
        private var boldDepth = 0
        private var italicDepth = 0
        private var monoDepth = 0
        private var blockquoteDepth = 0
        private var activeHeadingLevel = 0
        private var inListItem = false
        private val listStack = ArrayDeque<ListContext>()

        fun handleTag(tagBody: String) {
            if (tagBody.isEmpty()) return
            if (tagBody.startsWith("/")) {
                handleClosingTag(
                    tagBody
                        .substring(1)
                        .trim()
                        .substringAfter(':')
                        .lowercase(),
                )
                return
            }
            val selfClosing = tagBody.endsWith("/")
            val clean = if (selfClosing) tagBody.dropLast(1).trim() else tagBody
            val spaceIdx = clean.indexOfFirst { it.isWhitespace() }
            val tagName =
                (if (spaceIdx < 0) clean else clean.substring(0, spaceIdx))
                    .substringAfter(':')
                    .lowercase()
            val attrText = if (spaceIdx < 0) "" else clean.substring(spaceIdx + 1)
            handleOpeningTag(tagName, attrText, selfClosing)
        }

        private fun handleOpeningTag(
            tag: String,
            attrText: String,
            selfClosing: Boolean,
        ) {
            if (tag in SKIP_TAGS) {
                if (!selfClosing) skipDepth++
                return
            }
            if (skipDepth > 0) return
            if (handleInlineOpeningTag(tag, attrText, selfClosing)) return
            handleBlockOpeningTag(tag, selfClosing)
        }

        private fun handleInlineOpeningTag(
            tag: String,
            attrText: String,
            selfClosing: Boolean,
        ): Boolean {
            when (tag) {
                "br" -> appendLineBreak()
                "hr" -> emitDivider()
                "img", "image" -> emitImage(attrText)
                "b", "strong" -> if (!selfClosing) boldDepth++
                "i", "em", "cite" -> if (!selfClosing) italicDepth++
                "code", "tt", "kbd" -> if (!selfClosing) monoDepth++
                else -> return false
            }
            return true
        }

        private fun handleBlockOpeningTag(
            tag: String,
            selfClosing: Boolean,
        ) {
            when (tag) {
                "pre" -> startPreformatted(selfClosing)
                "ul" -> startList(ordered = false, selfClosing = selfClosing)
                "ol" -> startList(ordered = true, selfClosing = selfClosing)
                "blockquote" -> startBlockquote(selfClosing)
                "li" -> startListItem(selfClosing)
                "h1", "h2", "h3", "h4", "h5", "h6" -> startHeading(tag[1].digitToInt(), selfClosing)
                else -> if (tag in BLOCK_TAGS) flushCurrentBlock()
            }
        }

        private fun handleClosingTag(tag: String) {
            if (tag in SKIP_TAGS) {
                skipDepth = (skipDepth - 1).coerceAtLeast(0)
                return
            }
            if (skipDepth > 0) return
            when (tag) {
                "b", "strong" -> boldDepth = (boldDepth - 1).coerceAtLeast(0)
                "i", "em", "cite" -> italicDepth = (italicDepth - 1).coerceAtLeast(0)
                "code", "tt", "kbd" -> monoDepth = (monoDepth - 1).coerceAtLeast(0)
                "pre" -> {
                    flushCurrentBlock()
                    monoDepth = (monoDepth - 1).coerceAtLeast(0)
                }
                "ul", "ol" -> {
                    flushCurrentBlock()
                    if (listStack.isNotEmpty()) listStack.removeLast()
                }
                "blockquote" -> {
                    flushCurrentBlock()
                    blockquoteDepth = (blockquoteDepth - 1).coerceAtLeast(0)
                }
                "li" -> {
                    flushCurrentBlock()
                    inListItem = false
                }
                "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    flushCurrentBlock()
                    activeHeadingLevel = 0
                }
                else -> if (tag in BLOCK_TAGS) flushCurrentBlock()
            }
        }

        private fun startPreformatted(selfClosing: Boolean) {
            flushCurrentBlock()
            if (!selfClosing) monoDepth++
        }

        private fun startList(
            ordered: Boolean,
            selfClosing: Boolean,
        ) {
            flushCurrentBlock()
            if (!selfClosing) listStack.addLast(ListContext(ordered = ordered))
        }

        private fun startBlockquote(selfClosing: Boolean) {
            flushCurrentBlock()
            if (!selfClosing) blockquoteDepth++
        }

        private fun startListItem(selfClosing: Boolean) {
            flushCurrentBlock()
            if (!selfClosing) {
                listStack.lastOrNull()?.let { it.count++ }
                inListItem = true
            }
        }

        private fun startHeading(
            level: Int,
            selfClosing: Boolean,
        ) {
            flushCurrentBlock()
            if (!selfClosing) activeHeadingLevel = level
        }

        private fun emitDivider() {
            flushCurrentBlock()
            blocks.add(ContentBlock.Divider)
        }

        private fun emitImage(attrText: String) {
            val attrs = XmlMiniParser.parseAttributes(attrText)
            val rawSrc =
                attrs.entries
                    .firstOrNull { (k, _) ->
                        val local = k.substringAfter(':').lowercase()
                        local == "src" || local == "href"
                    }?.value ?: return
            val resolved = ZipSafety.resolveRelativePath(chapterBaseDir, rawSrc) ?: return
            val alt =
                attrs.entries
                    .firstOrNull { it.key.lowercase() == "alt" }
                    ?.value
                    .orEmpty()
                    .trim()
            flushCurrentBlock()
            blocks.add(ContentBlock.Image(resolvedPath = resolved, altText = alt))
        }

        private fun appendLineBreak() {
            if (currentRuns.isNotEmpty()) {
                appendStyledRun("\n")
            }
        }

        fun appendText(raw: String) {
            if (skipDepth > 0 || raw.isEmpty()) return
            appendRawText(XmlMiniParser.decodeEntities(raw))
        }

        fun appendRawText(decoded: String) {
            if (skipDepth > 0 || decoded.isEmpty()) return
            val collapsed = collapseWhitespace(decoded)
            if (collapsed.isEmpty()) return
            appendStyledRun(collapsed)
        }

        private fun appendStyledRun(text: String) {
            val bold = boldDepth > 0
            val italic = italicDepth > 0
            val mono = monoDepth > 0
            val prev = currentRuns.lastOrNull()
            val cleaned = if (prev == null && text.startsWith(" ")) text.trimStart(' ') else text
            if (cleaned.isEmpty()) return
            val deduped =
                if (prev != null && prev.text.endsWith(" ") && cleaned.startsWith(" ")) {
                    cleaned.trimStart(' ')
                } else {
                    cleaned
                }
            if (deduped.isEmpty()) return
            val nextRun = StyledRun(text = deduped, bold = bold, italic = italic, monospace = mono)
            if (prev != null && hasSameStyle(prev, nextRun)) {
                currentRuns[currentRuns.lastIndex] = prev.copy(text = prev.text + deduped)
            } else {
                currentRuns.add(nextRun)
            }
        }

        private fun hasSameStyle(
            a: StyledRun,
            b: StyledRun,
        ): Boolean = a.bold == b.bold && a.italic == b.italic && a.monospace == b.monospace

        fun flushCurrentBlock() {
            if (currentRuns.isEmpty()) return
            val trimmed = trimRuns(currentRuns)
            currentRuns.clear()
            if (trimmed.isEmpty()) return
            val block =
                when {
                    activeHeadingLevel in 1..6 -> ContentBlock.Heading(activeHeadingLevel, trimmed)
                    inListItem -> {
                        val ctx = listStack.lastOrNull()
                        ContentBlock.ListItem(
                            ordered = ctx?.ordered ?: false,
                            index = ctx?.count ?: 1,
                            runs = trimmed,
                        )
                    }
                    blockquoteDepth > 0 -> ContentBlock.Blockquote(trimmed)
                    else -> ContentBlock.Paragraph(trimmed)
                }
            blocks.add(block)
        }

        private fun collapseWhitespace(text: String): String {
            val sb = StringBuilder(text.length)
            var lastWasSpace = false
            for (ch in text) {
                if (ch.isWhitespace() && ch != '\u00A0') {
                    if (!lastWasSpace) {
                        sb.append(' ')
                        lastWasSpace = true
                    }
                } else {
                    sb.append(ch)
                    lastWasSpace = false
                }
            }
            return sb.toString()
        }

        private fun trimRuns(runs: List<StyledRun>): List<StyledRun> {
            val copy = runs.toMutableList()
            while (copy.isNotEmpty() && copy.first().text.isBlank()) copy.removeAt(0)
            while (copy.isNotEmpty() && copy.last().text.isBlank()) copy.removeAt(copy.lastIndex)
            if (copy.isEmpty()) return emptyList()
            copy[0] = copy[0].copy(text = copy[0].text.trimStart())
            val last = copy.lastIndex
            copy[last] = copy[last].copy(text = copy[last].text.trimEnd())
            return copy.filter { it.text.isNotEmpty() }
        }
    }

    private class ListContext(
        val ordered: Boolean,
        var count: Int = 0,
    )
}
