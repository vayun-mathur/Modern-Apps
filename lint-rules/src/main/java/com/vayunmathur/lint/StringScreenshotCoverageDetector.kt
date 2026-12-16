package com.vayunmathur.lint

import com.android.tools.lint.client.api.LintDriver
import com.android.tools.lint.client.api.UElementHandler
import com.android.tools.lint.detector.api.Category
import com.android.tools.lint.detector.api.Context
import com.android.tools.lint.detector.api.Detector
import com.android.tools.lint.detector.api.Implementation
import com.android.tools.lint.detector.api.Issue
import com.android.tools.lint.detector.api.JavaContext
import com.android.tools.lint.detector.api.Location
import com.android.tools.lint.detector.api.Scope
import com.android.tools.lint.detector.api.Severity
import com.android.tools.lint.detector.api.SourceCodeScanner
import org.jetbrains.uast.UElement
import org.jetbrains.uast.UFile
import java.io.File
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Every translatable string in an app with Compose screenshot tests must be
 * covered by a screenshot capture with an exact red-box bounding rect in
 * `metadata_data/photos/<module-key>/strings.json`.
 *
 * `git.maproj.org/translate` displays ONLY screenshots that carry an exact
 * pixel bounding box `[x, y, w, h]` produced by `./gradlew :<module>:metadata`
 * (via `PreviewStringCapture` in `:library:ui` and `PreviewStringsManifest` in
 * `build-logic`). Without a `strings.json` entry, translators see no visual
 * context for that string.
 *
 * Fix: add or update a `@PreviewTest` under `src/screenshotTest/` that renders
 * the string (use `group = "translate"` for non-store states such as empty
 * states, error banners, snackbars, or dialogs so F-Droid store listings stay
 * clean), wrap custom-theme previews in `PreviewStringCapture { ... }`, and
 * run `./gradlew :<module>:metadata`.
 *
 * Genuinely non-UI strings that never appear inside any Compose hierarchy
 * (AndroidManifest labels, NotificationChannel names/descriptions, OS intent
 * chooser titles, AppWidget provider XML descriptions) may be exempted by
 * placing `<!-- STRING SCREENSHOT EXCEPTION: <reason> -->` in the comment
 * block immediately preceding the `<string>` or `<plurals>` entry. A blank
 * reason, or an exception on a string that IS now covered in `strings.json`,
 * is itself an error so exemptions stay honest.
 *
 * Scope: modules with both `src/screenshotTest` and
 * `src/main/res/values/strings.xml` (libraries, watch-faces, and modules
 * without screenshot tests are skipped). `translatable="false"` entries are
 * skipped.
 */
class StringScreenshotCoverageDetector : Detector(), SourceCodeScanner {

    private var visitedMainSource = false

    override fun getApplicableUastTypes(): List<Class<out UElement>> =
        listOf(UFile::class.java)

    override fun createUastHandler(context: JavaContext): UElementHandler =
        object : UElementHandler() {
            override fun visitFile(node: UFile) {
                val p = context.file.invariantSeparatorsPath
                if (!p.contains("/src/test/") && !p.contains("/src/androidTest/")) {
                    visitedMainSource = true
                }
            }
        }

    override fun afterCheckProject(context: Context) {
        if (!visitedMainSource) return
        visitedMainSource = false
        val projectDir = context.project.dir
        val screenshotTestDir = File(projectDir, "src/screenshotTest")
        if (!screenshotTestDir.isDirectory) return
        val stringsXml = File(projectDir, "src/main/res/values/strings.xml")
        if (!stringsXml.isFile) return

        val (moduleKey, photosDir) = resolvePhotosDir(projectDir) ?: return
        val gradlePath = ":${moduleKey.replace('-', ':')}"
        val covered = loadValidCoveredStrings(photosDir)
        val xmlText = stringsXml.readText()
        val reported = reportedSetFor(context.driver)

        var prevEnd = 0
        for (match in ENTRY_REGEX.findAll(xmlText)) {
            val attrs = match.groupValues[2].ifEmpty { match.groupValues[5] }
            val name = NAME_ATTR_REGEX.find(attrs)?.groupValues?.get(1) ?: run {
                prevEnd = match.range.last + 1
                continue
            }
            if (NON_TRANSLATABLE_REGEX.containsMatchIn(attrs)) {
                prevEnd = match.range.last + 1
                continue
            }

            val prefix = xmlText.substring(prevEnd, match.range.first)
            if (TTS_CATEGORY_REGEX.containsMatchIn(prefix)) {
                prevEnd = match.range.last + 1
                continue
            }
            val exceptionMatch = findExceptionInComments(prefix)
            val isCovered = name in covered
            val startOffset = match.range.first
            val endOffset = (match.range.first + match.value.indexOf('>').coerceAtLeast(1) + 1)
                .coerceAtMost(xmlText.length)

            when {
                exceptionMatch != null -> {
                    val reason = exceptionMatch.trim()
                    if (reason.isEmpty()) {
                        reportOnce(
                            context,
                            reported,
                            stringsXml,
                            startOffset,
                            endOffset,
                            "STRING SCREENSHOT EXCEPTION for `$name` must state a non-empty reason.",
                        )
                    } else if (isCovered) {
                        reportOnce(
                            context,
                            reported,
                            stringsXml,
                            startOffset,
                            endOffset,
                            "Stale STRING SCREENSHOT EXCEPTION for `$name`: it is now covered in `metadata_data/photos/$moduleKey/strings.json` — remove the exception comment.",
                        )
                    }
                }
                !isCovered -> {
                    reportOnce(
                        context,
                        reported,
                        stringsXml,
                        startOffset,
                        endOffset,
                        "String `$name` has no red-box screenshot capture in `metadata_data/photos/$moduleKey/strings.json`. " +
                            "Add a `@PreviewTest` (use `group = \"translate\"` for non-store states) rendering `R.string.$name` " +
                            "and run `./gradlew $gradlePath:metadata`, or mark genuinely non-UI strings with " +
                            "`<!-- STRING SCREENSHOT EXCEPTION: <reason> -->`.",
                    )
                }
            }
            prevEnd = match.range.last + 1
        }
    }

    private fun reportOnce(
        context: Context,
        reported: MutableSet<String>,
        file: File,
        startOffset: Int,
        endOffset: Int,
        message: String,
    ) {
        val key = "${file.canonicalPath}:$startOffset:$message"
        if (!reported.add(key)) return
        val content = file.readText()
        val location = Location.create(file, content, startOffset, endOffset)
        context.report(ISSUE, location, message)
    }

    companion object {
        private val REPORTED_BY_DRIVER: MutableMap<LintDriver, MutableSet<String>> =
            Collections.synchronizedMap(WeakHashMap())

        private fun reportedSetFor(driver: LintDriver): MutableSet<String> =
            REPORTED_BY_DRIVER.computeIfAbsent(driver) { ConcurrentHashMap.newKeySet() }

        private val ENTRY_REGEX = Regex(
            """<(string|plurals)\s([^>]*)>(.*?)</\1>|<(string|plurals)\s([^>]*)/>""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        )
        private val NAME_ATTR_REGEX = Regex("""\bname\s*=\s*"([^"]+)"""")
        private val NON_TRANSLATABLE_REGEX = Regex("""\btranslatable\s*=\s*"false"""")
        private val XML_COMMENT_REGEX = Regex("""<!--(.*?)-->""", setOf(RegexOption.DOT_MATCHES_ALL))
        private val EXCEPTION_MARKER_REGEX = Regex("""STRING\s+SCREENSHOT\s+EXCEPTION\s*:(.*)""")
        private val TTS_CATEGORY_REGEX = Regex("""<!--\s*STRING\s+CATEGORY\s*:\s*tts\s*-->""", RegexOption.IGNORE_CASE)
        private val PROJECT_DIR_REMAP = Regex(
            """project\("(:[^"]+)"\)\.projectDir\s*=\s*file\("([^"]+)"\)""",
        )

        // Matches `"key": [ ... ]` top-level entries in strings.json (formatted by PreviewStringsManifest).
        private val JSON_KEY_REGEX = Regex(""""([^"]+)"\s*:\s*\[(.*?)\]""", setOf(RegexOption.DOT_MATCHES_ALL))
        private val JSON_HIT_REGEX = Regex(
            """\{[^{}]*"shot"\s*:\s*"([^"]+)"[^{}]*"box"\s*:\s*\[\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*\][^{}]*\}|\{[^{}]*"box"\s*:\s*\[\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*\][^{}]*"shot"\s*:\s*"([^"]+)"[^{}]*\}""",
        )

        internal fun findExceptionInComments(prefix: String): String? {
            for (comment in XML_COMMENT_REGEX.findAll(prefix)) {
                val body = comment.groupValues[1]
                val hit = EXCEPTION_MARKER_REGEX.find(body)
                if (hit != null) return hit.groupValues[1]
            }
            return null
        }

        internal fun resolvePhotosDir(projectDir: File): Pair<String, File>? {
            // Unit-test layout: metadata_data/photos/<key>/ inside projectDir itself.
            val localPhotos = File(projectDir, "metadata_data/photos")
            if (localPhotos.isDirectory) {
                val child = localPhotos.listFiles()?.firstOrNull { it.isDirectory }
                if (child != null) return child.name to child
                return projectDir.name to File(localPhotos, projectDir.name)
            }
            // Normal monorepo layout: walk up to settings.gradle.kts.
            var cur: File? = projectDir.canonicalFile
            while (cur != null) {
                val settings = File(cur, "settings.gradle.kts")
                if (settings.isFile) {
                    val relPosix = projectDir.canonicalFile.relativeTo(cur).invariantSeparatorsPath
                    val remapped = parseRemappings(settings)[relPosix]
                    val gradlePath = remapped ?: ":${relPosix.replace('/', ':')}"
                    val key = gradlePath.removePrefix(":").replace(':', '-')
                    return key to File(cur, "metadata_data/photos/$key")
                }
                cur = cur.parentFile
            }
            return null
        }

        private fun parseRemappings(settingsFile: File): Map<String, String> {
            val out = mutableMapOf<String, String>()
            val text = runCatching { settingsFile.readText() }.getOrDefault("")
            for (m in PROJECT_DIR_REMAP.findAll(text)) {
                val gradlePath = m.groupValues[1]
                val fsDir = m.groupValues[2].replace('\\', '/').trim('/')
                out[fsDir] = gradlePath
            }
            return out
        }

        internal fun loadValidCoveredStrings(photosDir: File): Set<String> {
            val manifest = File(photosDir, "strings.json")
            if (!manifest.isFile) return emptySet()
            val text = runCatching { manifest.readText() }.getOrDefault("")
            val out = mutableSetOf<String>()
            // Walk top-level `"key": [ ... ]` blocks respecting nested `[x, y, w, h]`.
            var i = 0
            while (i < text.length) {
                val keyStart = text.indexOf('"', i)
                if (keyStart < 0) break
                val keyEnd = text.indexOf('"', keyStart + 1)
                if (keyEnd < 0) break
                val key = text.substring(keyStart + 1, keyEnd)
                var j = keyEnd + 1
                while (j < text.length && text[j].isWhitespace()) j++
                if (j >= text.length || text[j] != ':') {
                    i = keyEnd + 1
                    continue
                }
                j++
                while (j < text.length && text[j].isWhitespace()) j++
                if (j >= text.length || text[j] != '[') {
                    i = j
                    continue
                }
                val arrStart = j + 1
                var depth = 1
                j++
                while (j < text.length && depth > 0) {
                    when (text[j]) {
                        '[' -> depth++
                        ']' -> depth--
                    }
                    j++
                }
                val arrBody = text.substring(arrStart, (j - 1).coerceAtLeast(arrStart))
                if (hasValidBoxHit(arrBody, photosDir)) {
                    out.add(key)
                }
                i = j
            }
            return out
        }

        private fun hasValidBoxHit(arrBody: String, photosDir: File): Boolean {
            for (m in JSON_HIT_REGEX.findAll(arrBody)) {
                val shot = m.groupValues[1].ifEmpty { m.groupValues[10] }
                val w = (m.groupValues[4].ifEmpty { m.groupValues[8] }).toIntOrNull() ?: 0
                val h = (m.groupValues[5].ifEmpty { m.groupValues[9] }).toIntOrNull() ?: 0
                if (w > 0 && h > 0 && File(photosDir, shot).isFile) {
                    return true
                }
            }
            return false
        }

        val ISSUE: Issue = Issue.create(
            id = "StringScreenshotCoverage",
            briefDescription = "String has no red-box screenshot capture",
            explanation = """
                Every translatable string in an app with Compose screenshot tests must be \
                rendered in at least one `@PreviewTest` so `./gradlew :<module>:metadata` \
                records its exact pixel bounding box in `metadata_data/photos/<module>/strings.json` \
                for `git.maproj.org/translate`. Use `group = "translate"` for non-store states \
                (empty states, error banners, snackbars, dialogs) so store listings stay clean. \
                Genuinely non-UI strings (manifest labels, notification channels, OS chooser \
                titles, widget provider XML descriptions) may be exempted with \
                `<!-- STRING SCREENSHOT EXCEPTION: <reason> -->`.
            """.trimIndent(),
            category = Category.I18N,
            priority = 7,
            severity = Severity.ERROR,
            implementation = Implementation(
                StringScreenshotCoverageDetector::class.java,
                Scope.JAVA_FILE_SCOPE,
            ),
        )
    }
}
