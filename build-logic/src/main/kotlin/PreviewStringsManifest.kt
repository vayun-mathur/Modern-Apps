import java.io.File
import java.io.RandomAccessFile
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * Builds `metadata_data/photos/<module-key>/strings.json` from the semantics
 * text/bounds dumps produced by `PreviewStringCaptureHost` during `:metadata`
 * Compose screenshot tests.
 *
 * Consumed by `git.maproj.org/translate` (`location_share_server`
 * `src/handlers/translate/shots.rs`) to display an inline cropped zoom and a
 * full-screen highlight box over each string's exact location on the PNG.
 */
object PreviewStringsManifest {

    data class RenderedShot(
        val functionName: String,
        val previewName: String,
        val shotRelPath: String, // e.g. "phone/1.png"
        val pngFile: File,
    )

    private data class CaptureNode(
        val kind: String,
        val x: Int,
        val y: Int,
        val w: Int,
        val h: Int,
        val text: String,
    )

    private data class StringPattern(
        val name: String,
        val exact: String?, // non-null when no format placeholders
        val regex: Regex?, // non-null when format placeholders present
        val literalLen: Int, // specificity rank for regex matches
    )

    private data class ShotHit(
        val shot: String,
        val preview: String,
        val box: IntArray, // [x, y, w, h]
        val imgSize: IntArray, // [w, h]
    )

    fun writeManifest(
        stringsXml: File,
        mainSrcDir: File,
        previewSrcDir: File,
        captureDir: File,
        renderedShots: List<RenderedShot>,
        outputFile: File,
    ): Int {
        if (!stringsXml.isFile || !captureDir.isDirectory) return 0
        val patterns = parseStringsXml(stringsXml)
        if (patterns.isEmpty()) return 0

        val exactIndex = patterns.filter { it.exact != null }.groupBy { it.exact!! }
        val lowerIndex = patterns.filter { it.exact != null && it.exact.length >= 3 }
            .groupBy { it.exact!!.lowercase() }
        val regexPatterns = patterns.filter { it.regex != null }.sortedByDescending { it.literalLen }
        val previewReachable = computePreviewReachable(mainSrcDir, previewSrcDir)

        val byKey = sortedMapOf<String, MutableList<ShotHit>>()
        for (rs in renderedShots) {
            val mainTsv = File(captureDir, "${rs.functionName}.tsv")
            val popupTsv = File(captureDir, "${rs.functionName}.popup.tsv")
            if (!mainTsv.isFile && !popupTsv.isFile) continue
            val dims = pngDimensions(rs.pngFile) ?: continue
            val nodes = ArrayList<CaptureNode>()
            if (popupTsv.isFile) nodes.addAll(readTsv(popupTsv, dims[0], dims[1]))
            if (mainTsv.isFile) nodes.addAll(readTsv(mainTsv, dims[0], dims[1]))
            if (nodes.isEmpty()) continue
            val reachable = previewReachable[rs.functionName].orEmpty()

            // Prefer visible `text` / `edit` nodes over `desc` (a11y) when both match.
            val orderedNodes = nodes.sortedBy { if (it.kind == "desc") 1 else 0 }
            val matchedInShot = mutableSetOf<String>()

            for (node in orderedNodes) {
                val exactCandidates = exactIndex[node.text]
                    ?: if (node.text.length >= 3) lowerIndex[node.text.lowercase()] else null
                if (!exactCandidates.isNullOrEmpty()) {
                    val chosen = pickCandidates(exactCandidates, reachable)
                    for (pat in chosen) {
                        if (matchedInShot.add(pat.name)) {
                            byKey.getOrPut(pat.name) { mutableListOf() }.add(
                                ShotHit(rs.shotRelPath, rs.previewName, intArrayOf(node.x, node.y, node.w, node.h), dims)
                            )
                        }
                    }
                    continue
                }
                // Format-string / plural regex match.
                val regexCandidates = regexPatterns.filter { it.regex!!.matches(node.text) }
                if (regexCandidates.isNotEmpty()) {
                    val chosen = pickCandidates(regexCandidates, reachable).take(1)
                    for (pat in chosen) {
                        if (matchedInShot.add(pat.name)) {
                            byKey.getOrPut(pat.name) { mutableListOf() }.add(
                                ShotHit(rs.shotRelPath, rs.previewName, intArrayOf(node.x, node.y, node.w, node.h), dims)
                            )
                        }
                    }
                }
            }
        }

        if (byKey.isEmpty()) return 0
        outputFile.parentFile?.mkdirs()
        outputFile.writeText(renderJson(byKey))
        return byKey.size
    }

    private fun pickCandidates(candidates: List<StringPattern>, reachable: Set<String>): List<StringPattern> {
        if (candidates.size == 1) return candidates
        val inGraph = candidates.filter { it.name in reachable }
        return if (inGraph.isNotEmpty()) inGraph else candidates
    }

    private fun readTsv(file: File, imgW: Int, imgH: Int): List<CaptureNode> {
        val out = ArrayList<CaptureNode>()
        file.forEachLine { line ->
            val parts = line.split('\t', limit = 6)
            if (parts.size < 6) return@forEachLine
            val x = parts[1].toIntOrNull() ?: return@forEachLine
            val y = parts[2].toIntOrNull() ?: return@forEachLine
            val w = parts[3].toIntOrNull() ?: return@forEachLine
            val h = parts[4].toIntOrNull() ?: return@forEachLine
            val text = parts[5].trim()
            if (text.isEmpty() || w <= 0 || h <= 0) return@forEachLine
            // Ignore nodes scrolled completely outside the rendered PNG.
            if (x >= imgW || y >= imgH || x + w <= 0 || y + h <= 0) return@forEachLine
            val cx = x.coerceIn(0, imgW - 1)
            val cy = y.coerceIn(0, imgH - 1)
            val cw = (x + w).coerceAtMost(imgW) - cx
            val ch = (y + h).coerceAtMost(imgH) - cy
            if (cw > 0 && ch > 0) {
                out.add(CaptureNode(parts[0], cx, cy, cw, ch, text))
            }
        }
        return out
    }

    private fun pngDimensions(png: File): IntArray? {
        if (!png.isFile || png.length() < 24) return null
        return try {
            RandomAccessFile(png, "r").use { raf ->
                val head = ByteArray(24)
                raf.readFully(head)
                if (head[0] != 0x89.toByte() || head[1] != 'P'.code.toByte()) return null
                val w = ((head[16].toInt() and 0xFF) shl 24) or
                    ((head[17].toInt() and 0xFF) shl 16) or
                    ((head[18].toInt() and 0xFF) shl 8) or
                    (head[19].toInt() and 0xFF)
                val h = ((head[20].toInt() and 0xFF) shl 24) or
                    ((head[21].toInt() and 0xFF) shl 16) or
                    ((head[22].toInt() and 0xFF) shl 8) or
                    (head[23].toInt() and 0xFF)
                if (w > 0 && h > 0) intArrayOf(w, h) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private val FORMAT_SPEC = Regex("%(?:\\d+\\$)?[-#+ 0,(]*(?:\\d+)?(?:\\.\\d+)?[a-zA-Z%]")

    private fun parseStringsXml(file: File): List<StringPattern> {
        val out = ArrayList<StringPattern>()
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        val doc = factory.newDocumentBuilder().parse(file)
        val root = doc.documentElement ?: return out
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val el = node as Element
            val name = el.getAttribute("name")
            if (name.isBlank()) continue
            when (el.tagName) {
                "string" -> {
                    val text = androidUnescape(el.textContent.trim())
                    addPattern(out, name, text)
                }
                "plurals" -> {
                    val items = el.getElementsByTagName("item")
                    for (j in 0 until items.length) {
                        val text = androidUnescape(items.item(j).textContent.trim())
                        addPattern(out, name, text)
                    }
                }
            }
        }
        return out
    }

    private val WHITESPACE_RUN = Regex("\\s+")

    private fun addPattern(out: MutableList<StringPattern>, name: String, display: String) {
        val clean = WHITESPACE_RUN.replace(display, " ").trim()
        if (clean.isEmpty()) return
        val specs = FORMAT_SPEC.findAll(clean).filter { it.value != "%%" }.toList()
        if (specs.isEmpty()) {
            out.add(StringPattern(name, clean.replace("%%", "%"), null, clean.length))
            return
        }
        val sb = StringBuilder("^")
        var pos = 0
        var litLen = 0
        for (m in FORMAT_SPEC.findAll(clean)) {
            if (m.range.first > pos) {
                val lit = clean.substring(pos, m.range.first)
                sb.append(Regex.escape(lit))
                litLen += lit.length
            }
            if (m.value == "%%") {
                sb.append("%")
                litLen += 1
            } else {
                val conv = m.value.last()
                sb.append(
                    when (conv) {
                        'd', 'i' -> "-?\\d+(?:[,\\s]\\d+)*"
                        'f', 'e', 'g' -> "-?\\d+(?:[.,]\\d+)?"
                        else -> ".+?"
                    }
                )
            }
            pos = m.range.last + 1
        }
        if (pos < clean.length) {
            val lit = clean.substring(pos)
            sb.append(Regex.escape(lit))
            litLen += lit.length
        }
        sb.append("$")
        // Require at least 2 literal characters so bare "%1$s" does not match every text node.
        if (litLen >= 2) {
            out.add(StringPattern(name, null, Regex(sb.toString()), litLen))
        }
    }

    private fun androidUnescape(raw: String): String {
        val s = if (raw.length >= 2 && raw.startsWith('"') && raw.endsWith('"')) {
            raw.substring(1, raw.length - 1)
        } else {
            raw
        }
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    '\'', '"', '@', '?', '\\' -> out.append(n)
                    else -> {
                        out.append('\\')
                        out.append(n)
                    }
                }
                i += 2
            } else {
                out.append(c)
                i += 1
            }
        }
        return out.toString()
    }

    /** Lightweight static call graph so duplicate English labels disambiguate to the preview's screen. */
    private fun computePreviewReachable(mainSrcDir: File, previewSrcDir: File): Map<String, Set<String>> {
        if (!mainSrcDir.isDirectory || !previewSrcDir.isDirectory) return emptyMap()
        val declRe = Regex("""\b(?:fun|class|object|enum\s+class)\s+([A-Z]\w+)""")
        val rStrRe = Regex("""\bR\.(?:string|plurals)\.(\w+)""")
        val callRe = Regex("""\b([A-Z]\w+)\s*(?:\(|<|\{|\.)""")

        val texts = mainSrcDir.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .map { it.nameWithoutExtension to it.readText() }.toList()
        val allSyms = HashSet<String>()
        for ((stem, t) in texts) {
            allSyms.add(stem)
            declRe.findAll(t).forEach { allSyms.add(it.groupValues[1]) }
        }
        val symStrings = HashMap<String, MutableSet<String>>()
        val symCalls = HashMap<String, MutableSet<String>>()
        for ((stem, t) in texts) {
            val strs = rStrRe.findAll(t).map { it.groupValues[1] }.toSet()
            val calls = callRe.findAll(t).map { it.groupValues[1] }.filter { it in allSyms }.toSet()
            val decls = declRe.findAll(t).map { it.groupValues[1] }.toMutableSet().apply { add(stem) }
            for (d in decls) {
                symStrings.getOrPut(d) { HashSet() }.addAll(strs)
                symCalls.getOrPut(d) { HashSet() }.addAll(calls - d)
            }
        }

        val funRe = Regex("""fun\s+(Preview\d\w*)\s*\([^)]*\)\s*\{""")
        val result = HashMap<String, Set<String>>()
        previewSrcDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val t = f.readText()
            for (m in funRe.findAll(t)) {
                val fn = m.groupValues[1]
                var i = m.range.last + 1
                var depth = 1
                while (i < t.length && depth > 0) {
                    if (t[i] == '{') depth++ else if (t[i] == '}') depth--
                    i++
                }
                val body = t.substring(m.range.last + 1, (i - 1).coerceAtLeast(m.range.last + 1))
                val found = HashSet<String>()
                rStrRe.findAll(body).forEach { found.add(it.groupValues[1]) }
                val visited = HashSet<String>()
                val q = ArrayDeque<String>()
                callRe.findAll(body).map { it.groupValues[1] }.filter { it in allSyms }.forEach {
                    if (visited.add(it)) q.addLast(it)
                }
                while (q.isNotEmpty()) {
                    val cur = q.removeFirst()
                    symStrings[cur]?.let { found.addAll(it) }
                    symCalls[cur]?.forEach { nxt -> if (visited.add(nxt)) q.addLast(nxt) }
                }
                result[fn] = found
            }
        }
        return result
    }

    private fun renderJson(map: Map<String, List<ShotHit>>): String {
        val sb = StringBuilder("{\n")
        val entries = map.entries.toList()
        entries.forEachIndexed { idx, (key, hits) ->
            sb.append("  ").append(jsonStr(key)).append(": [\n")
            hits.forEachIndexed { j, h ->
                sb.append("    {\"shot\": ").append(jsonStr(h.shot))
                    .append(", \"preview\": ").append(jsonStr(h.preview))
                    .append(", \"box\": [")
                    .append(h.box[0]).append(", ").append(h.box[1]).append(", ")
                    .append(h.box[2]).append(", ").append(h.box[3]).append("]")
                    .append(", \"img_size\": [").append(h.imgSize[0]).append(", ").append(h.imgSize[1]).append("]}")
                if (j + 1 < hits.size) sb.append(',')
                sb.append('\n')
            }
            sb.append("  ]")
            if (idx + 1 < entries.size) sb.append(',')
            sb.append('\n')
        }
        sb.append("}\n")
        return sb.toString()
    }

    private fun jsonStr(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }
}
