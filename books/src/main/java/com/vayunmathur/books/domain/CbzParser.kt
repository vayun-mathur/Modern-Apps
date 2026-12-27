package com.vayunmathur.books.domain

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Parsed metadata and natural-sorted image entries of a CBZ comic archive. */
data class ParsedCbz(
    val title: String,
    val author: String,
    val pageEntryPaths: List<String>,
    val coverEntryPath: String?,
)

/** Result of parsing a CBZ archive. */
sealed interface CbzParseResult {
    /** Valid CBZ archive with at least one image page. */
    data class Success(
        val comic: ParsedCbz,
    ) : CbzParseResult

    /** Malformed, empty, or unsafe CBZ archive rejected without throwing. */
    data class Failure(
        val reason: String,
    ) : CbzParseResult
}

/**
 * Pure Kotlin/JVM CBZ comic archive parser.
 *
 * Validates every entry against ZIP-slip traversal via [ZipSafety], ignores macOS metadata forks,
 * extracts optional `ComicInfo.xml` metadata, and sorts pages using [NaturalSort].
 */
object CbzParser {
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

    /** Parses page list and optional ComicInfo metadata from [cbzFile]. */
    fun parse(
        cbzFile: File,
        fallbackTitle: String = "",
    ): CbzParseResult {
        if (!cbzFile.isFile) return CbzParseResult.Failure("File does not exist")
        return openZipSafe(cbzFile) { zip ->
            if (!ZipSafety.validateZipEntries(zip)) {
                return@openZipSafe CbzParseResult.Failure("Archive contains unsafe or excessive entries")
            }
            val pages = mutableListOf<String>()
            var comicInfoPath: String? = null
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val safePath = ZipSafety.sanitizeZipEntryPath(entry.name) ?: continue
                if (isIgnoredMetadataEntry(safePath)) continue
                if (safePath.substringAfterLast('/').equals("ComicInfo.xml", ignoreCase = true)) {
                    comicInfoPath = safePath
                } else if (isSupportedImage(safePath)) {
                    pages.add(safePath)
                }
            }
            if (pages.isEmpty()) {
                return@openZipSafe CbzParseResult.Failure("CBZ archive contains no supported images")
            }
            val sortedPages = pages.sortedWith(NaturalSort)
            val (metaTitle, metaAuthor) = readComicInfo(zip, comicInfoPath)
            val title = metaTitle.ifBlank { fallbackTitle.ifBlank { "Untitled Comic" } }
            CbzParseResult.Success(
                ParsedCbz(
                    title = title,
                    author = metaAuthor,
                    pageEntryPaths = sortedPages,
                    coverEntryPath = sortedPages.firstOrNull(),
                ),
            )
        } ?: CbzParseResult.Failure("Invalid or unreadable CBZ archive")
    }

    /** Safely reads bounded image bytes for a single CBZ page at [entryPath]. */
    fun readPageBytes(
        cbzFile: File,
        entryPath: String,
    ): ByteArray? =
        openZipSafe(cbzFile) { zip ->
            ZipSafety.readBoundedEntryBytes(zip, entryPath, ZipSafety.MAX_IMAGE_ENTRY_BYTES)
        }

    /** True when [path] ends with a supported raster comic page extension. */
    fun isSupportedImage(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    private fun isIgnoredMetadataEntry(normalizedPath: String): Boolean {
        val segments = normalizedPath.split('/')
        return segments.any { it.equals("__MACOSX", ignoreCase = true) || it.startsWith("._") }
    }

    private fun readComicInfo(
        zip: ZipFile,
        comicInfoPath: String?,
    ): Pair<String, String> {
        if (comicInfoPath == null) return "" to ""
        val bytes =
            ZipSafety.readBoundedEntryBytes(zip, comicInfoPath, ZipSafety.MAX_TEXT_ENTRY_BYTES)
                ?: return "" to ""
        val doc = XmlMiniParser.parse(bytes.toString(StandardCharsets.UTF_8))
        val series =
            doc
                .descendantsNamed("series")
                .firstOrNull()
                ?.fullText()
                .orEmpty()
                .trim()
        val title =
            doc
                .descendantsNamed("title")
                .firstOrNull()
                ?.fullText()
                .orEmpty()
                .trim()
        val number =
            doc
                .descendantsNamed("number")
                .firstOrNull()
                ?.fullText()
                .orEmpty()
                .trim()
        val writer =
            doc
                .descendantsNamed("writer")
                .firstOrNull()
                ?.fullText()
                .orEmpty()
                .trim()
        val combinedTitle =
            when {
                series.isNotEmpty() && number.isNotEmpty() -> "$series #$number"
                title.isNotEmpty() -> title
                else -> series
            }
        return combinedTitle to writer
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
}
