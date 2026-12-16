package com.vayunmathur.lint

import com.android.tools.lint.detector.api.Category
import com.android.tools.lint.detector.api.Context
import com.android.tools.lint.detector.api.Detector
import com.android.tools.lint.detector.api.Implementation
import com.android.tools.lint.detector.api.Issue
import com.android.tools.lint.detector.api.Location
import com.android.tools.lint.detector.api.Scope
import com.android.tools.lint.detector.api.Severity
import java.io.File
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap

/**
 * Validates `<!-- STRING CATEGORY: visual|tts|accessibility -->` markers in
 * `src/main/res/values/strings.xml` so `git.maproj.org/translate` reliably
 * groups strings into Visual, TTS, and Accessibility sections.
 *
 * Unmarked entries default to `visual`. Any explicit `STRING CATEGORY:` comment
 * must name one of `visual`, `tts`, or `accessibility`, and must sit before a
 * translatable `<string>` or `<plurals>` entry (never orphaned or misspelled).
 */
class StringCategoryDetector : Detector() {
    override fun afterCheckEachProject(context: Context) {
        val stringsXml = File(context.project.dir, "src/main/res/values/strings.xml")
        if (!stringsXml.isFile) return
        if (!visitedFiles.add(stringsXml.canonicalPath)) return

        val xml = stringsXml.readText()
        var prevEnd = 0
        for (match in ENTRY_REGEX.findAll(xml)) {
            val prefix = xml.substring(prevEnd, match.range.first)
            val prefixBase = prevEnd
            prevEnd = match.range.last + 1
            validateCategoryComments(context, stringsXml, xml, prefix, prefixBase, orphaned = false)
        }
        val tail = xml.substring(prevEnd)
        validateCategoryComments(context, stringsXml, xml, tail, prevEnd, orphaned = true)
    }

    private fun validateCategoryComments(
        context: Context,
        stringsXml: File,
        xml: String,
        slice: String,
        baseOffset: Int,
        orphaned: Boolean,
    ) {
        for (cm in COMMENT_REGEX.findAll(slice)) {
            val catMatch = CATEGORY_REGEX.find(cm.groupValues[1]) ?: continue
            val raw = catMatch.groupValues[1].trim().lowercase()
            val off = baseOffset + cm.range.first
            val end = (baseOffset + cm.range.last + 1).coerceAtMost(xml.length)
            if (raw !in VALID_CATEGORIES) {
                context.report(
                    ISSUE,
                    Location.create(stringsXml, xml, off, end),
                    "Invalid STRING CATEGORY '$raw'. Allowed values are: visual, tts, accessibility.",
                )
            } else if (orphaned) {
                context.report(
                    ISSUE,
                    Location.create(stringsXml, xml, off, end),
                    "Orphaned STRING CATEGORY marker '$raw' with no following <string> or <plurals> entry.",
                )
            }
        }
    }

    companion object {
        private val visitedFiles = ConcurrentHashMap.newKeySet<String>()
        private val VALID_CATEGORIES = setOf("visual", "tts", "accessibility")
        private val ENTRY_REGEX = Regex(
            """<(string|plurals)\s([^>]*)>(.*?)</\1>|<(string|plurals)\s([^>]*)/>""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        )
        private val COMMENT_REGEX = Regex("""<!--(.*?)-->""", setOf(RegexOption.DOT_MATCHES_ALL))
        private val CATEGORY_REGEX = Regex("""STRING\s+CATEGORY\s*:(.*)""")

        internal fun resetVisitedForTests() {
            visitedFiles.clear()
        }

        val ISSUE: Issue = Issue.create(
            id = "StringCategory",
            briefDescription = "Validate STRING CATEGORY markers (visual, tts, accessibility) in values/strings.xml",
            explanation =
                "Every STRING CATEGORY marker in src/main/res/values/strings.xml must be one of " +
                    "'visual', 'tts', or 'accessibility' and precede a <string> or <plurals> entry so " +
                    "git.maproj.org/translate groups Visual, TTS, and Accessibility strings cleanly.",
            category = Category.I18N,
            priority = 7,
            severity = Severity.ERROR,
            implementation = Implementation(
                StringCategoryDetector::class.java,
                EnumSet.noneOf(Scope::class.java),
            ),
        )
    }
}
