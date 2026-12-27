package com.vayunmathur.books.domain

/**
 * Minimal pure-Kotlin XML node parser with zero DTD/XXE expansion.
 *
 * Used for EPUB `META-INF/container.xml`, OPF package manifests, NCX/EPUB3 navigation trees,
 * and CBZ `ComicInfo.xml`. Never throws on malformed input.
 */
object XmlMiniParser {
    /** Parsed XML element with lowercase local tag name, attributes, child elements, and text. */
    data class XmlElement(
        val name: String,
        val attributes: Map<String, String> = emptyMap(),
        val children: List<XmlElement> = emptyList(),
        val text: String = "",
    ) {
        /** Local element name stripped of any namespace prefix (`dc:title` -> `title`). */
        val localName: String
            get() = name.substringAfter(':').lowercase()

        /** Returns attribute value matching [attrName] by full or local name (case-insensitive). */
        fun attr(attrName: String): String? {
            val target = attrName.lowercase()
            return attributes.entries
                .firstOrNull { (k, _) ->
                    val lower = k.lowercase()
                    lower == target || lower.substringAfter(':') == target
                }?.value
        }

        /** Direct children whose local name matches [localTag] (case-insensitive). */
        fun childrenNamed(localTag: String): List<XmlElement> {
            val target = localTag.lowercase()
            return children.filter { it.localName == target }
        }

        /** All descendants whose local name matches [localTag] (case-insensitive) in document order. */
        fun descendantsNamed(localTag: String): List<XmlElement> {
            val target = localTag.lowercase()
            val out = mutableListOf<XmlElement>()
            collectDescendants(this, target, out)
            return out
        }

        /** Concatenated plain text of this element and all descendants. */
        fun fullText(): String = buildString { appendFullText(this@XmlElement, this) }.trim()
    }

    /** Parses [xml] into a synthetic root element containing top-level parsed elements. */
    fun parse(xml: String): XmlElement {
        val root = MutableNode("root")
        val stack = ArrayDeque<MutableNode>()
        stack.addLast(root)
        var pos = 0
        val len = xml.length
        while (pos < len) {
            val lt = xml.indexOf('<', pos)
            if (lt < 0) {
                appendText(stack.last(), xml.substring(pos))
                break
            }
            if (lt > pos) appendText(stack.last(), xml.substring(pos, lt))
            pos = consumeTagOrSpecial(xml, lt, stack)
        }
        return root.toImmutable()
    }

    /** Decodes standard XML, common HTML named entities, and decimal/hex numeric character references. */
    fun decodeEntities(raw: String): String {
        if (!raw.contains('&')) return raw
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            if (raw[i] == '&') {
                val semi = raw.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val entity = raw.substring(i + 1, semi)
                    val decoded = decodeSingleEntity(entity)
                    if (decoded != null) {
                        out.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            out.append(raw[i])
            i++
        }
        return out.toString()
    }

    private fun consumeTagOrSpecial(
        xml: String,
        lt: Int,
        stack: ArrayDeque<MutableNode>,
    ): Int {
        val len = xml.length
        if (xml.startsWith("<!--", lt)) {
            val end = xml.indexOf("-->", lt + 4)
            return if (end < 0) len else end + 3
        }
        if (xml.startsWith("<![CDATA[", lt)) {
            val end = xml.indexOf("]]>", lt + 9)
            val contentEnd = if (end < 0) len else end
            stack.last().text.append(xml.substring(lt + 9, contentEnd))
            return if (end < 0) len else end + 3
        }
        if (xml.startsWith("<?", lt)) {
            val end = xml.indexOf("?>", lt + 2)
            return if (end < 0) len else end + 2
        }
        if (xml.startsWith("<!", lt)) {
            return skipDeclaration(xml, lt)
        }
        val gt = findTagEnd(xml, lt + 1)
        if (gt < 0) return len
        val body = xml.substring(lt + 1, gt).trim()
        handleTagBody(body, stack)
        return gt + 1
    }

    private fun skipDeclaration(
        xml: String,
        start: Int,
    ): Int {
        var depth = 0
        var i = start
        while (i < xml.length) {
            when (xml[i]) {
                '<' -> depth++
                '>' -> {
                    depth--
                    if (depth <= 0) return i + 1
                }
            }
            i++
        }
        return xml.length
    }

    private fun handleTagBody(
        body: String,
        stack: ArrayDeque<MutableNode>,
    ) {
        if (body.isEmpty()) return
        if (body.startsWith("/")) {
            val closeLocal =
                body
                    .substring(1)
                    .trim()
                    .substringAfter(':')
                    .lowercase()
            popToMatchingTag(stack, closeLocal)
            return
        }
        val selfClosing = body.endsWith("/")
        val clean = if (selfClosing) body.dropLast(1).trim() else body
        val nameEnd = clean.indexOfFirst { it.isWhitespace() }
        val tagName = if (nameEnd < 0) clean else clean.substring(0, nameEnd)
        if (tagName.isEmpty()) return
        val attrPart = if (nameEnd < 0) "" else clean.substring(nameEnd + 1)
        val node = MutableNode(tagName, parseAttributes(attrPart))
        stack.last().children.add(node)
        if (!selfClosing && stack.size < MAX_DEPTH) {
            stack.addLast(node)
        }
    }

    private fun popToMatchingTag(
        stack: ArrayDeque<MutableNode>,
        closeLocal: String,
    ) {
        if (stack.size <= 1) return
        val matchIdx = stack.indexOfLast { it.localName == closeLocal }
        if (matchIdx <= 0) return
        while (stack.size > matchIdx) {
            stack.removeLast()
        }
    }

    /** Parses XML/HTML attributes from the interior of a start tag. */
    fun parseAttributes(attrText: String): Map<String, String> {
        if (attrText.isBlank()) return emptyMap()
        val attrs = LinkedHashMap<String, String>()
        var i = 0
        val len = attrText.length
        while (i < len) {
            i = skipWhitespace(attrText, i)
            if (i >= len) break
            i = parseNextAttribute(attrText, i, attrs)
        }
        return attrs
    }

    private fun parseNextAttribute(
        attrText: String,
        start: Int,
        attrs: MutableMap<String, String>,
    ): Int {
        val len = attrText.length
        var i = start
        while (i < len && attrText[i] != '=' && !attrText[i].isWhitespace()) i++
        val name = attrText.substring(start, i).trim()
        i = skipWhitespace(attrText, i)
        if (i < len && attrText[i] == '=') {
            val valueStart = skipWhitespace(attrText, i + 1)
            val (value, nextIdx) = readAttributeValue(attrText, valueStart)
            if (name.isNotEmpty()) attrs[name] = decodeEntities(value)
            return nextIdx
        }
        if (name.isNotEmpty()) attrs[name] = ""
        return i
    }

    private fun skipWhitespace(
        text: String,
        start: Int,
    ): Int {
        var i = start
        while (i < text.length && text[i].isWhitespace()) i++
        return i
    }

    private fun readAttributeValue(
        text: String,
        start: Int,
    ): Pair<String, Int> {
        if (start >= text.length) return "" to start
        val quote = text[start]
        if (quote == '"' || quote == '\'') {
            val end = text.indexOf(quote, start + 1)
            return if (end < 0) {
                text.substring(start + 1) to text.length
            } else {
                text.substring(start + 1, end) to (end + 1)
            }
        }
        var i = start
        while (i < text.length && !text[i].isWhitespace()) i++
        return text.substring(start, i) to i
    }

    private fun findTagEnd(
        xml: String,
        start: Int,
    ): Int {
        var inSingle = false
        var inDouble = false
        for (i in start until xml.length) {
            when (xml[i]) {
                '\'' -> if (!inDouble) inSingle = !inSingle
                '"' -> if (!inSingle) inDouble = !inDouble
                '>' -> if (!inSingle && !inDouble) return i
            }
        }
        return -1
    }

    private fun appendText(
        node: MutableNode,
        raw: String,
    ) {
        if (raw.isNotEmpty()) node.text.append(decodeEntities(raw))
    }

    private fun decodeSingleEntity(entity: String): String? {
        if (entity.startsWith("#")) {
            val codePoint =
                if (entity.startsWith("#x", ignoreCase = true)) {
                    entity.substring(2).toIntOrNull(16)
                } else {
                    entity.substring(1).toIntOrNull(10)
                }
            return if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                String(Character.toChars(codePoint))
            } else {
                null
            }
        }
        return NAMED_ENTITIES[entity]
    }

    private fun collectDescendants(
        node: XmlElement,
        target: String,
        out: MutableList<XmlElement>,
    ) {
        for (child in node.children) {
            if (child.localName == target) out.add(child)
            collectDescendants(child, target, out)
        }
    }

    private fun appendFullText(
        node: XmlElement,
        out: StringBuilder,
    ) {
        if (node.text.isNotEmpty()) out.append(node.text)
        for (child in node.children) {
            appendFullText(child, out)
        }
    }

    private class MutableNode(
        val name: String,
        val attributes: Map<String, String> = emptyMap(),
    ) {
        val localName: String = name.substringAfter(':').lowercase()
        val children = mutableListOf<MutableNode>()
        val text = StringBuilder()

        fun toImmutable(): XmlElement =
            XmlElement(
                name = name,
                attributes = attributes,
                children = children.map { it.toImmutable() },
                text = text.toString(),
            )
    }

    private const val MAX_DEPTH = 128

    private val NAMED_ENTITIES =
        mapOf(
            "amp" to "&",
            "lt" to "<",
            "gt" to ">",
            "quot" to "\"",
            "apos" to "'",
            "nbsp" to "\u00A0",
            "mdash" to "\u2014",
            "ndash" to "\u2013",
            "hellip" to "\u2026",
            "lsquo" to "\u2018",
            "rsquo" to "\u2019",
            "ldquo" to "\u201C",
            "rdquo" to "\u201D",
            "copy" to "\u00A9",
            "reg" to "\u00AE",
            "trade" to "\u2122",
            "bull" to "\u2022",
            "middot" to "\u00B7",
            "laquo" to "\u00AB",
            "raquo" to "\u00BB",
            "times" to "\u00D7",
            "divide" to "\u00F7",
        )
}
