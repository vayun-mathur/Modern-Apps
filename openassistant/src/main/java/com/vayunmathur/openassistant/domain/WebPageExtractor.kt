package com.vayunmathur.openassistant.domain

/**
 * On-device readable-text extraction for web_read (pure, unit-tested).
 *
 * Minimal tolerant extractor mirroring the old server reader's shape:
 * title (title tag, then og:title, then first h1) plus block text from
 * paragraphs/headings/list items/pre/blockquote under <main>, <article>
 * or <body>, with script/style/nav and other chrome stripped. It is a
 * deliberate small duplicate of the readability idea (news has its own
 * richer ArticleExtractor, module-private to news, so it is not reused).
 */
object WebPageExtractor {

    /** Extracted page: [title] may be blank, [text] is the readable body. */
    data class ExtractedPage(val title: String, val text: String)

    private val stripTags = listOf(
        "script", "style", "nav", "header", "footer", "aside", "form",
        "noscript", "iframe", "svg", "button", "select", "textarea",
    )

    // Precompiled once: extract() runs over up to 2M chars of page HTML, and
    // rebuilding ~25 Regex objects (each then scanning the whole body) per
    // call was pure overhead on every web_read.
    private val flags = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private val COMMENT_RE = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val CHROME_RES: List<Pair<Regex, Regex>> = stripTags.map { tag ->
        Regex("<$tag\\b[^>]*>.*?</$tag\\s*>", flags) to Regex("<$tag\\b[^>]*>.*\\z", flags)
    }
    private val UNCLOSED_HINT = Regex(
        "<(script|style|nav|header|footer|aside|form|noscript|iframe|svg|button|select|textarea)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val TITLE_RE = Regex("<title\\b[^>]*>(.*?)</title\\s*>", flags)
    private val OG_TITLE_RE = Regex("<meta\\b[^>]*property\\s*=\\s*\"og:title\"[^>]*>", RegexOption.IGNORE_CASE)
    private val H1_RE = Regex("<h1\\b[^>]*>(.*?)</h1\\s*>", flags)
    private val ROOT_RES = listOf("main", "article", "body").map { tag ->
        Regex("<$tag\\b[^>]*>(.*)</$tag\\s*>", flags)
    }
    private val BLOCK_RE = Regex("<(p|h1|h2|h3|h4|h5|h6|li|pre|blockquote)\\b[^>]*>(.*?)</\\1\\s*>", flags)
    private val TAG_RE = Regex("<[^>]*>")
    private val WS_RE = Regex("\\s+")
    private val HEX_ENTITY_RE = Regex("&#x([0-9a-fA-F]+);")
    private val DEC_ENTITY_RE = Regex("&#(\\d+);")
    /** Extracted text cap; see [blockTexts]. */
    const val MAX_EXTRACT_CHARS = 65_536
    private val CONTENT_ATTR_RE = Regex("content\\s*=\\s*\"([^\"]*)\"|content\\s*=\\s*'([^']*)'", RegexOption.IGNORE_CASE)

    fun extract(html: String): ExtractedPage {
        val withoutComments = html.replace(COMMENT_RE, " ")
        val stripped = stripChromeBlocks(withoutComments)
        val title = extractTitle(stripped)
        val root = rootInner(stripped)
        val blocks = blockTexts(root)
        val text = if (blocks.isNotEmpty()) {
            blocks.joinToString("\n\n")
        } else {
            collapseWs(stripTags(root))
        }
        return ExtractedPage(title, text)
    }

    /** Plain-text pages: body is the text itself, title is its first line. */
    fun extractPlainText(body: String): ExtractedPage {
        val title = body.lineSequence().firstOrNull()?.trim()?.take(200).orEmpty()
        return ExtractedPage(title, body)
    }

    private fun stripChromeBlocks(html: String): String {
        var out = html
        for ((closed, unclosed) in CHROME_RES) {
            out = out.replace(closed, " ")
            // Unclosed chrome opener: drop from the tag to end of input. Only
            // scanned when a lone opener survives the closed-block pass, so
            // well-formed pages pay one pass per tag, not two.
            if (closed.find(out) == null && UNCLOSED_HINT.containsMatchIn(out)) {
                out = out.replace(unclosed, " ")
            }
        }
        return out
    }

    private fun extractTitle(html: String): String {
        val titleTag = TITLE_RE.find(html)?.groupValues?.get(1)?.let { collapseWs(stripTags(it)) }.orEmpty()
        if (titleTag.isNotBlank()) return titleTag
        val og = OG_TITLE_RE.find(html)?.value?.let { attrValue(it, "content") }.orEmpty()
        if (og.isNotBlank()) return collapseWs(og)
        return H1_RE.find(html)?.groupValues?.get(1)?.let { collapseWs(stripTags(it)) }.orEmpty()
    }

    private fun attrValue(tag: String, name: String): String? {
        if (name != "content") return null
        val m = CONTENT_ATTR_RE.find(tag) ?: return null
        return m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
    }

    /** Inner HTML of <main>, else <article>, else <body>, else the whole input. */
    private fun rootInner(html: String): String {
        for (re in ROOT_RES) {
            val m = re.find(html)
            if (m != null) return m.groupValues[1]
        }
        return html
    }

    private fun blockTexts(root: String): List<String> {
        // Stop once far more text is collected than any caller can use:
        // web_read pages at 6000 chars and the extract cache retains 24k,
        // so extracting a 450 KB article body to completion is wasted CPU
        // and memory on device. Pages remain pageable up to the cap.
        val out = ArrayList<String>()
        var chars = 0
        for (m in BLOCK_RE.findAll(root)) {
            val text = collapseWs(stripTags(m.groupValues[2]))
            if (text.isEmpty()) continue
            out += text
            chars += text.length
            if (chars >= MAX_EXTRACT_CHARS) break
        }
        return out
    }

    fun stripTags(fragment: String): String =
        decodeEntities(fragment.replace(TAG_RE, " "))

    fun collapseWs(text: String): String = text.split(WS_RE).filter { it.isNotEmpty() }.joinToString(" ")

    fun decodeEntities(text: String): String {
        var out = text
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        out = HEX_ENTITY_RE.replace(out) { m ->
            m.groupValues[1].toIntOrNull(16)?.takeIf { it in 0..0x10FFFF }?.let { Character.toChars(it).concatToString() } ?: m.value
        }
        out = DEC_ENTITY_RE.replace(out) { m ->
            m.groupValues[1].toIntOrNull()?.takeIf { it in 0..0x10FFFF }?.let { Character.toChars(it).concatToString() } ?: m.value
        }
        // &amp; last so &amp;lt; stays a literal &lt; text, not a tag char.
        return out.replace("&amp;", "&")
    }
}

/** Why a tool-supplied URL was refused on device, as a stable error code. */
data class UrlRefusal(val code: String, val message: String)

/**
 * Proportionate on-device URL sanity for web_read: http/https only, a real
 * host, and no localhost / .local / private-or-reserved IP-literal targets.
 * (Unlike the old server fetcher there is no DNS pinning on device: the
 * user's own assistant fetches a URL the model chose, so scheme + literal
 * checks plus size/timeout caps in the fetcher are the proportionate bar.)
 */
/** Outcome of [WebReadUrlPolicy.validate]: the usable URL, or why it was refused. */
sealed interface UrlCheck {
    data class Ok(val url: String) : UrlCheck
    data class Refused(val refusal: UrlRefusal) : UrlCheck
}

object WebReadUrlPolicy {

    fun validate(raw: String): UrlCheck {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return UrlCheck.Refused(UrlRefusal("invalid_url", "empty url"))
        val uri = try {
            java.net.URI(trimmed)
        } catch (expected: Exception) {
            return UrlCheck.Refused(UrlRefusal("invalid_url", "unparseable url"))
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return UrlCheck.Refused(UrlRefusal("unsupported_scheme", "unsupported scheme: ${scheme ?: "none"}"))
        }
        val host = uri.host?.lowercase()?.trimEnd('.')
            ?: return UrlCheck.Refused(UrlRefusal("invalid_url", "url has no host"))
        if (
            host == "localhost" ||
            host.endsWith(".localhost") ||
            host == "localhost.localdomain" ||
            host.endsWith(".local")
        ) {
            return UrlCheck.Refused(UrlRefusal("blocked_url", "internal hostnames are not allowed"))
        }
        val literal = host.removePrefix("[").removeSuffix("]")
        if (isNumericIpv4Like(literal)) {
            if (!isCanonicalIpv4Literal(literal) || !isPublicIpv4(literal)) {
                return UrlCheck.Refused(UrlRefusal("blocked_url", "host is a non-public address"))
            }
        }
        if (literal.contains(':') && !isPublicIpv6(literal)) {
            return UrlCheck.Refused(UrlRefusal("blocked_url", "host is a non-public address"))
        }
        return UrlCheck.Ok(trimmed)
    }

    /** Refusal for [url], or null when it passes — for the fetcher's final-URL recheck. */
    fun refusalFor(url: String): UrlRefusal? = when (val r = validate(url)) {
        is UrlCheck.Ok -> null
        is UrlCheck.Refused -> r.refusal
    }

    /** Matches canonical dotted-quad IPv4 as well as shorthand/decimal/hex/octal IPv4 forms. */
    private fun isNumericIpv4Like(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size !in 1..4) return false
        return parts.all { part ->
            if (part.isEmpty()) return@all false
            if (part.startsWith("0x")) {
                part.length > 2 && part.drop(2).all { it in '0'..'9' || it in 'a'..'f' }
            } else {
                part.all(Char::isDigit)
            }
        }
    }

    private fun isCanonicalIpv4Literal(host: String): Boolean =
        host.split('.').let { parts ->
            parts.size == 4 && parts.all { p ->
                p.isNotEmpty() && p.all(Char::isDigit) && (p.length == 1 || !p.startsWith('0'))
            }
        }

    private fun isPublicIpv4(host: String): Boolean {
        val o = host.split('.').map { it.toIntOrNull() ?: return false }
        return isPublicIpv4Octets(o)
    }

    private fun isPublicIpv4Octets(o: List<Int>): Boolean {
        if (o.size != 4 || o.any { it !in 0..255 }) return false
        if (o[0] == 0 || o[0] == 10 || o[0] == 127) return false
        if (o[0] == 172 && o[1] in 16..31) return false
        if (o[0] == 192 && o[1] == 168) return false
        if (o[0] == 169 && o[1] == 254) return false
        if (o[0] == 100 && o[1] in 64..127) return false
        if (o[0] == 192 && o[1] == 0 && o[2] == 2) return false
        if (o[0] == 198 && o[1] == 51 && o[2] == 100) return false
        if (o[0] == 203 && o[1] == 0 && o[2] == 113) return false
        if (o[0] == 198 && (o[1] == 18 || o[1] == 19)) return false
        if (o[0] >= 224) return false
        return true
    }

    private fun isPublicIpv6(host: String): Boolean {
        // Zone-scoped IPv6 literals (e.g. fe80::1%eth0) are never globally routable.
        if ('%' in host) return false
        val bytes = parseIpv6Bytes(host.lowercase()) ?: return false
        val b = IntArray(16) { bytes[it].toInt() and 0xFF }
        // Unspecified :: and loopback ::1.
        val first15Zero = (0 until 15).all { b[it] == 0 }
        if (first15Zero && (b[15] == 0 || b[15] == 1)) return false
        // IPv4-mapped ::ffff:0:0/96 (both dotted and hex forms) & IPv4-compatible ::/96.
        val first10Zero = (0 until 10).all { b[it] == 0 }
        if (first10Zero && b[10] == 0xFF && b[11] == 0xFF) {
            return isPublicIpv4Octets(listOf(b[12], b[13], b[14], b[15]))
        }
        if (first10Zero && b[10] == 0 && b[11] == 0) {
            return isPublicIpv4Octets(listOf(b[12], b[13], b[14], b[15]))
        }
        // IPv4-translated ::ffff:0:0:0/96 and NAT64 well-known 64:ff9b::/96.
        val first8Zero = (0 until 8).all { b[it] == 0 }
        if (first8Zero && b[8] == 0xFF && b[9] == 0xFF && b[10] == 0 && b[11] == 0) {
            return isPublicIpv4Octets(listOf(b[12], b[13], b[14], b[15]))
        }
        if (b[0] == 0x00 && b[1] == 0x64 && b[2] == 0xFF && b[3] == 0x9B && (4 until 12).all { b[it] == 0 }) {
            return isPublicIpv4Octets(listOf(b[12], b[13], b[14], b[15]))
        }
        // Unique-local fc00::/7, link-local fe80::/10, site-local fec0::/10, multicast ff00::/8.
        if ((b[0] and 0xFE) == 0xFC) return false
        if (b[0] == 0xFE && (b[1] and 0xC0) == 0x80) return false
        if (b[0] == 0xFE && (b[1] and 0xC0) == 0xC0) return false
        if (b[0] == 0xFF) return false
        // Documentation 2001:db8::/32 and discard-only 100::/64.
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x0D && b[3] == 0xB8) return false
        if (b[0] == 0x01 && b[1] == 0x00 && (2 until 8).all { b[it] == 0 }) return false
        return true
    }

    /** Parses a literal IPv6 address (with optional `::` and dotted-IPv4 tail) into 16 bytes. */
    private fun parseIpv6Bytes(raw: String): ByteArray? {
        val normalized = expandEmbeddedIpv4(raw) ?: return null
        val halves = normalized.split("::")
        if (halves.size > 2) return null
        val left = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
        val right = if (halves.size == 2 && halves[1].isNotEmpty()) halves[1].split(':') else emptyList()
        val missing = if (halves.size == 2) 8 - (left.size + right.size) else 0
        if (missing < 0 || (halves.size == 1 && left.size != 8)) return null
        val groups = ArrayList<Int>(8)
        for (part in left) groups += parseHexGroup(part) ?: return null
        repeat(missing) { groups += 0 }
        for (part in right) groups += parseHexGroup(part) ?: return null
        if (groups.size != 8) return null
        return ByteArray(16) { i ->
            val group = groups[i / 2]
            if (i % 2 == 0) (group ushr 8).toByte() else (group and 0xFF).toByte()
        }
    }

    private fun expandEmbeddedIpv4(raw: String): String? {
        if ('.' !in raw) return raw
        val lastColon = raw.lastIndexOf(':')
        if (lastColon < 0) return null
        val v4 = raw.substring(lastColon + 1)
        if (!isCanonicalIpv4Literal(v4)) return null
        val o = v4.split('.').map { it.toIntOrNull() ?: return null }
        if (o.any { it !in 0..255 }) return null
        val hi = ((o[0] shl 8) or o[1]).toString(16)
        val lo = ((o[2] shl 8) or o[3]).toString(16)
        return raw.substring(0, lastColon + 1) + "$hi:$lo"
    }

    private fun parseHexGroup(part: String): Int? {
        if (part.isEmpty() || part.length > 4) return null
        return part.toIntOrNull(16)?.takeIf { it in 0..0xFFFF }
    }
}
