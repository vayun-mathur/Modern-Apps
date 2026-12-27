package com.vayunmathur.books.domain

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Spine chapter entry resolved from an EPUB OPF package document. */
data class EpubSpineItem(
    val id: String,
    val entryPath: String,
    val title: String,
)

/** Table-of-contents entry linking a heading label to its spine chapter index. */
data class TocEntry(
    val title: String,
    val entryPath: String,
    val chapterIndex: Int,
    val depth: Int = 0,
)

/** Complete parsed metadata, cover reference, reading spine, and TOC for an EPUB archive. */
data class ParsedEpubMetadata(
    val title: String,
    val author: String,
    val language: String,
    val description: String,
    val opfPath: String,
    val coverEntryPath: String?,
    val spine: List<EpubSpineItem>,
    val toc: List<TocEntry>,
)

/** Result of parsing an EPUB archive. */
sealed interface EpubParseResult {
    /** Valid EPUB parsed cleanly. */
    data class Success(
        val book: ParsedEpubMetadata,
    ) : EpubParseResult

    /** Malformed, unreadable, or unsafe EPUB rejected cleanly without throwing. */
    data class Failure(
        val reason: String,
    ) : EpubParseResult
}

/**
 * Pure Kotlin/JVM EPUB2 & EPUB3 reader and search engine.
 *
 * Parses `META-INF/container.xml`, OPF metadata/manifest/spine, cover image hints, EPUB3 Nav
 * documents, and EPUB2 NCX tables of contents with strict ZIP-slip and bounded-read protection.
 */
object EpubParser {
    private const val CONTAINER_PATH = "META-INF/container.xml"
    private const val DEFAULT_SNIPPET_RADIUS = 55
    private const val DEFAULT_MAX_SEARCH_HITS = 200

    /** Parses archive metadata, spine, cover path, and TOC from [epubFile]. */
    fun parseMetadata(
        epubFile: File,
        fallbackTitle: String = "",
    ): EpubParseResult {
        if (!epubFile.isFile) return EpubParseResult.Failure("File does not exist")
        return openZipSafe(epubFile) { zip ->
            if (!ZipSafety.validateZipEntries(zip)) {
                return@openZipSafe EpubParseResult.Failure("Archive contains unsafe or excessive entries")
            }
            val opfPath =
                resolveOpfPath(zip)
                    ?: return@openZipSafe EpubParseResult.Failure("Missing OPF package document")
            val opfBytes =
                ZipSafety.readBoundedEntryBytes(zip, opfPath, ZipSafety.MAX_TEXT_ENTRY_BYTES)
                    ?: return@openZipSafe EpubParseResult.Failure("Cannot read OPF package document")
            parseOpf(zip, opfPath, opfBytes.toString(StandardCharsets.UTF_8), fallbackTitle)
        } ?: EpubParseResult.Failure("Invalid or unreadable EPUB archive")
    }

    /** Loads and parses one spine chapter at [chapterEntryPath] into reflowable [ContentBlock]s. */
    fun loadChapter(
        epubFile: File,
        chapterEntryPath: String,
    ): List<ContentBlock> {
        val safePath = ZipSafety.sanitizeZipEntryPath(chapterEntryPath) ?: return emptyList()
        return openZipSafe(epubFile) { zip ->
            val bytes =
                ZipSafety.readBoundedEntryBytes(zip, safePath, ZipSafety.MAX_TEXT_ENTRY_BYTES)
                    ?: return@openZipSafe emptyList()
            XhtmlParser.parse(bytes.toString(StandardCharsets.UTF_8), ZipSafety.parentDir(safePath))
        }.orEmpty()
    }

    /** Safely extracts bounded bytes for a cover or embedded image inside [epubFile]. */
    fun extractEntryBytes(
        epubFile: File,
        entryPath: String,
        maxBytes: Long = ZipSafety.MAX_IMAGE_ENTRY_BYTES,
    ): ByteArray? =
        openZipSafe(epubFile) { zip ->
            ZipSafety.readBoundedEntryBytes(zip, entryPath, maxBytes)
        }

    /** Runs a case-insensitive full-text search across all chapters in [spine]. */
    fun searchBook(
        epubFile: File,
        spine: List<EpubSpineItem>,
        query: String,
        maxResults: Int = DEFAULT_MAX_SEARCH_HITS,
    ): List<BookSearchHit> {
        val needle = query.trim()
        if (needle.isEmpty() || spine.isEmpty() || maxResults <= 0) return emptyList()
        val hits = mutableListOf<BookSearchHit>()
        val searchContext = SearchContext(needle = needle, maxResults = maxResults, out = hits)
        openZipSafe(epubFile) { zip ->
            for ((chapterIndex, item) in spine.withIndex()) {
                if (hits.size >= maxResults) break
                val bytes =
                    ZipSafety.readBoundedEntryBytes(zip, item.entryPath, ZipSafety.MAX_TEXT_ENTRY_BYTES)
                        ?: continue
                val blocks =
                    XhtmlParser.parse(
                        bytes.toString(StandardCharsets.UTF_8),
                        ZipSafety.parentDir(item.entryPath),
                    )
                collectChapterHits(blocks, chapterIndex, item.title, searchContext)
            }
        }
        return hits
    }

    private fun collectChapterHits(
        blocks: List<ContentBlock>,
        chapterIndex: Int,
        chapterTitle: String,
        context: SearchContext,
    ) {
        for ((blockIndex, block) in blocks.withIndex()) {
            if (context.out.size >= context.maxResults) return
            val plain = block.plainText()
            if (plain.isEmpty()) continue
            var searchFrom = 0
            while (context.out.size < context.maxResults) {
                val matchIdx = plain.indexOf(context.needle, startIndex = searchFrom, ignoreCase = true)
                if (matchIdx < 0) break
                context.out.add(
                    buildSearchHit(
                        plain = plain,
                        matchRange = matchIdx until (matchIdx + context.needle.length),
                        chapterIndex = chapterIndex,
                        chapterTitle = chapterTitle,
                        paragraphIndex = blockIndex,
                    ),
                )
                searchFrom = matchIdx + context.needle.length.coerceAtLeast(1)
            }
        }
    }

    private fun buildSearchHit(
        plain: String,
        matchRange: IntRange,
        chapterIndex: Int,
        chapterTitle: String,
        paragraphIndex: Int,
    ): BookSearchHit {
        val matchIdx = matchRange.first
        val matchLen = matchRange.last - matchRange.first + 1
        val start = (matchIdx - DEFAULT_SNIPPET_RADIUS).coerceAtLeast(0)
        val end = (matchIdx + matchLen + DEFAULT_SNIPPET_RADIUS).coerceAtMost(plain.length)
        val prefix = if (start > 0) "\u2026" else ""
        val suffix = if (end < plain.length) "\u2026" else ""
        val snippet = prefix + plain.substring(start, end) + suffix
        val adjustedStart = (matchIdx - start) + prefix.length
        return BookSearchHit(
            chapterIndex = chapterIndex,
            chapterTitle = chapterTitle,
            paragraphIndex = paragraphIndex,
            snippet = snippet,
            matchStart = adjustedStart,
            matchEnd = (adjustedStart + matchLen).coerceAtMost(snippet.length),
        )
    }

    private fun resolveOpfPath(zip: ZipFile): String? {
        val containerBytes = ZipSafety.readBoundedEntryBytes(zip, CONTAINER_PATH, ZipSafety.MAX_TEXT_ENTRY_BYTES)
        if (containerBytes != null) {
            val doc = XmlMiniParser.parse(containerBytes.toString(StandardCharsets.UTF_8))
            val fullPath =
                doc
                    .descendantsNamed("rootfile")
                    .firstOrNull { !it.attr("full-path").isNullOrBlank() }
                    ?.attr("full-path")
            if (!fullPath.isNullOrBlank()) {
                ZipSafety.sanitizeZipEntryPath(fullPath)?.let { return it }
            }
        }
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (!entry.isDirectory && entry.name.endsWith(".opf", ignoreCase = true)) {
                ZipSafety.sanitizeZipEntryPath(entry.name)?.let { return it }
            }
        }
        return null
    }

    private fun parseOpf(
        zip: ZipFile,
        opfPath: String,
        opfXml: String,
        fallbackTitle: String,
    ): EpubParseResult {
        val opfDir = ZipSafety.parentDir(opfPath)
        val root = XmlMiniParser.parse(opfXml)
        val metadataEl = root.descendantsNamed("metadata").firstOrNull()
        val manifest = parseManifest(root, opfDir)
        val spineIds = parseSpineIds(root)
        if (spineIds.isEmpty()) return EpubParseResult.Failure("EPUB spine contains no chapters")

        val title =
            metadataEl
                ?.descendantsNamed("title")
                ?.firstOrNull()
                ?.fullText()
                .orEmpty()
                .ifBlank { fallbackTitle.ifBlank { "Untitled" } }
        val author =
            metadataEl
                ?.descendantsNamed("creator")
                ?.map { it.fullText() }
                ?.filter { it.isNotBlank() }
                ?.joinToString(", ")
                .orEmpty()
        val language =
            metadataEl
                ?.descendantsNamed("language")
                ?.firstOrNull()
                ?.fullText()
                .orEmpty()
        val description =
            metadataEl
                ?.descendantsNamed("description")
                ?.firstOrNull()
                ?.fullText()
                .orEmpty()
        val coverPath = resolveCoverPath(metadataEl, manifest)

        val rawSpine =
            spineIds.mapNotNull { id ->
                val item = manifest[id] ?: return@mapNotNull null
                EpubSpineItem(id = id, entryPath = item.entryPath, title = "")
            }
        if (rawSpine.isEmpty()) return EpubParseResult.Failure("EPUB spine items missing from manifest")

        val spineIndexByPath = rawSpine.withIndex().associate { (idx, item) -> item.entryPath to idx }
        val toc = resolveToc(zip, root, manifest, spineIndexByPath, rawSpine)
        val tocTitleByIndex = toc.groupBy { it.chapterIndex }.mapValues { it.value.first().title }
        val titledSpine =
            rawSpine.mapIndexed { idx, item ->
                item.copy(title = tocTitleByIndex[idx] ?: "Chapter ${idx + 1}")
            }
        return EpubParseResult.Success(
            ParsedEpubMetadata(
                title = title,
                author = author,
                language = language,
                description = description,
                opfPath = opfPath,
                coverEntryPath = coverPath,
                spine = titledSpine,
                toc = toc,
            ),
        )
    }

    private fun parseManifest(
        root: XmlMiniParser.XmlElement,
        opfDir: String,
    ): Map<String, ManifestEntry> {
        val manifestEl = root.descendantsNamed("manifest").firstOrNull() ?: return emptyMap()
        val map = LinkedHashMap<String, ManifestEntry>()
        for (item in manifestEl.childrenNamed("item")) {
            val id = item.attr("id")?.trim().orEmpty()
            val href = item.attr("href")?.trim().orEmpty()
            if (id.isEmpty() || href.isEmpty()) continue
            val resolved = ZipSafety.resolveRelativePath(opfDir, href) ?: continue
            map[id] =
                ManifestEntry(
                    id = id,
                    entryPath = resolved,
                    mediaType = item.attr("media-type").orEmpty().lowercase(),
                    properties = item.attr("properties").orEmpty().lowercase(),
                )
        }
        return map
    }

    private fun parseSpineIds(root: XmlMiniParser.XmlElement): List<String> {
        val spineEl = root.descendantsNamed("spine").firstOrNull() ?: return emptyList()
        return spineEl
            .childrenNamed("itemref")
            .filter { it.attr("linear")?.lowercase() != "no" }
            .mapNotNull { it.attr("idref")?.trim()?.takeIf { id -> id.isNotEmpty() } }
    }

    private fun resolveCoverPath(
        metadataEl: XmlMiniParser.XmlElement?,
        manifest: Map<String, ManifestEntry>,
    ): String? {
        manifest.values
            .firstOrNull { entry ->
                entry.properties.split(' ').any { it == "cover-image" }
            }?.let { return it.entryPath }

        val metaCoverId =
            metadataEl
                ?.childrenNamed("meta")
                ?.firstOrNull { it.attr("name")?.equals("cover", ignoreCase = true) == true }
                ?.attr("content")
                ?.trim()
        if (!metaCoverId.isNullOrEmpty()) {
            manifest[metaCoverId]?.let { return it.entryPath }
        }

        return manifest.values
            .firstOrNull { entry ->
                entry.mediaType.startsWith("image/") &&
                    (
                        entry.id.contains("cover", ignoreCase = true) ||
                            entry.entryPath.contains("cover", ignoreCase = true)
                    )
            }?.entryPath
    }

    private fun resolveToc(
        zip: ZipFile,
        opfRoot: XmlMiniParser.XmlElement,
        manifest: Map<String, ManifestEntry>,
        spineIndexByPath: Map<String, Int>,
        spine: List<EpubSpineItem>,
    ): List<TocEntry> {
        val navEntry =
            manifest.values.firstOrNull { entry ->
                entry.properties.split(' ').any { it == "nav" }
            }
        if (navEntry != null) {
            val navToc = parseEpub3Nav(zip, navEntry.entryPath, spineIndexByPath)
            if (navToc.isNotEmpty()) return navToc
        }
        val spineTocId = opfRoot.descendantsNamed("spine").firstOrNull()?.attr("toc")
        val ncxEntry =
            spineTocId?.let { manifest[it] }
                ?: manifest.values.firstOrNull { it.mediaType == "application/x-dtbncx+xml" }
        if (ncxEntry != null) {
            val ncxToc = parseNcx(zip, ncxEntry.entryPath, spineIndexByPath)
            if (ncxToc.isNotEmpty()) return ncxToc
        }
        return spine.mapIndexed { idx, item ->
            TocEntry(title = "Chapter ${idx + 1}", entryPath = item.entryPath, chapterIndex = idx, depth = 0)
        }
    }

    private fun parseEpub3Nav(
        zip: ZipFile,
        navPath: String,
        spineIndexByPath: Map<String, Int>,
    ): List<TocEntry> {
        val bytes = ZipSafety.readBoundedEntryBytes(zip, navPath, ZipSafety.MAX_TEXT_ENTRY_BYTES) ?: return emptyList()
        val navDir = ZipSafety.parentDir(navPath)
        val doc = XmlMiniParser.parse(bytes.toString(StandardCharsets.UTF_8))
        val navEl =
            doc.descendantsNamed("nav").firstOrNull { el ->
                el.attr("type")?.lowercase()?.contains("toc") == true
            } ?: doc.descendantsNamed("nav").firstOrNull() ?: return emptyList()
        val entries = mutableListOf<TocEntry>()
        val topList = navEl.childrenNamed("ol").firstOrNull() ?: return emptyList()
        walkNavList(topList, navDir, spineIndexByPath, 0, entries)
        return entries
    }

    private fun walkNavList(
        ol: XmlMiniParser.XmlElement,
        navDir: String,
        spineIndexByPath: Map<String, Int>,
        depth: Int,
        out: MutableList<TocEntry>,
    ) {
        for (li in ol.childrenNamed("li")) {
            val anchor = li.childrenNamed("a").firstOrNull()
            val href = anchor?.attr("href")
            val label = anchor?.fullText().orEmpty().trim()
            if (!href.isNullOrBlank() && label.isNotEmpty()) {
                val resolved = ZipSafety.resolveRelativePath(navDir, href)
                val chapterIdx = resolved?.let { spineIndexByPath[it] }
                if (resolved != null && chapterIdx != null) {
                    out.add(TocEntry(title = label, entryPath = resolved, chapterIndex = chapterIdx, depth = depth))
                }
            }
            for (nested in li.childrenNamed("ol")) {
                walkNavList(nested, navDir, spineIndexByPath, depth + 1, out)
            }
        }
    }

    private fun parseNcx(
        zip: ZipFile,
        ncxPath: String,
        spineIndexByPath: Map<String, Int>,
    ): List<TocEntry> {
        val bytes = ZipSafety.readBoundedEntryBytes(zip, ncxPath, ZipSafety.MAX_TEXT_ENTRY_BYTES) ?: return emptyList()
        val ncxDir = ZipSafety.parentDir(ncxPath)
        val doc = XmlMiniParser.parse(bytes.toString(StandardCharsets.UTF_8))
        val navMap = doc.descendantsNamed("navmap").firstOrNull() ?: return emptyList()
        val out = mutableListOf<TocEntry>()
        walkNcxPoints(navMap, ncxDir, spineIndexByPath, 0, out)
        return out
    }

    private fun walkNcxPoints(
        parent: XmlMiniParser.XmlElement,
        ncxDir: String,
        spineIndexByPath: Map<String, Int>,
        depth: Int,
        out: MutableList<TocEntry>,
    ) {
        for (point in parent.childrenNamed("navpoint")) {
            val label =
                point
                    .childrenNamed("navlabel")
                    .firstOrNull()
                    ?.childrenNamed("text")
                    ?.firstOrNull()
                    ?.fullText()
                    .orEmpty()
                    .trim()
            val src = point.childrenNamed("content").firstOrNull()?.attr("src")
            if (label.isNotEmpty() && !src.isNullOrBlank()) {
                val resolved = ZipSafety.resolveRelativePath(ncxDir, src)
                val chapterIdx = resolved?.let { spineIndexByPath[it] }
                if (resolved != null && chapterIdx != null) {
                    out.add(TocEntry(title = label, entryPath = resolved, chapterIndex = chapterIdx, depth = depth))
                }
            }
            walkNcxPoints(point, ncxDir, spineIndexByPath, depth + 1, out)
        }
    }

    private fun <T> openZipSafe(
        file: File,
        block: (ZipFile) -> T,
    ): T? =
        try {
            ZipFile(file).use(block)
        } catch (_: ZipException) {
            null
        } catch (_: IOException) {
            null
        }

    private data class SearchContext(
        val needle: String,
        val maxResults: Int,
        val out: MutableList<BookSearchHit>,
    )

    private data class ManifestEntry(
        val id: String,
        val entryPath: String,
        val mediaType: String,
        val properties: String,
    )
}
