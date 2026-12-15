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
 * Mandates that every format placeholder (`%1$s`, `%1$d`, `%2$.1f`, …) inside
 * every translatable `<string>` or `<plurals>` in `src/main/res/values/strings.xml`
 * is wrapped in `<xliff:g id="<semantic_name>" example="<realistic_example>">...</xliff:g>`
 * with both `id` and `example` non-blank.
 *
 * Why: `git.maproj.org/translate` renders each placeholder as an atomic named
 * chip pill so translators never see raw printf syntax like `%1$d` or `%1$s`.
 */
class XliffPlaceholderDetector : Detector() {
    override fun afterCheckEachProject(context: Context) {
        val projectDir = context.project.dir
        val stringsXml = File(projectDir, "src/main/res/values/strings.xml")
        if (!stringsXml.isFile) return
        val canonicalKey = stringsXml.canonicalPath
        if (!visitedFiles.add(canonicalKey)) return

        val xml = stringsXml.readText()
        var prevEnd = 0
        for (match in ENTRY_REGEX.findAll(xml)) {
            val tag = match.groupValues[1]
            val attrs = match.groupValues[2]
            val body = match.groupValues[3]
            val name = NAME_ATTR.find(attrs)?.groupValues?.get(1) ?: continue
            val prefix = xml.substring(prevEnd, match.range.first)
            val prefixBase = prevEnd
            prevEnd = match.range.last + 1
            if (NON_TRANSLATABLE.containsMatchIn(attrs) || NON_FORMATTED.containsMatchIn(attrs)) continue
            val entryOffset = match.range.first

            for (cm in COMMENT_REGEX.findAll(prefix)) {
                val cbody = cm.groupValues[1]
                if (EXCEPTION_MARKER.containsMatchIn(cbody)) continue
                val bareInComment = FORMAT_SPEC_REGEX.findAll(cbody).map { it.value }.toList()
                if (bareInComment.isNotEmpty()) {
                    val off = prefixBase + cm.range.first
                    context.report(
                        ISSUE,
                        Location.create(stringsXml, xml, off, (off + 40).coerceAtMost(xml.length)),
                        "Context comment above '$name' mentions raw format specifier(s) ${bareInComment.joinToString(", ")}. " +
                            "Refer to placeholders by their <xliff:g> id (e.g. {count}) instead of raw printf syntax.",
                    )
                }
            }

            if (tag == "plurals") {
                for (item in ITEM_REGEX.findAll(body)) {
                    checkBody(
                        context = context,
                        stringsXml = stringsXml,
                        xml = xml,
                        name = "$name[${item.groupValues[1]}]",
                        body = item.groupValues[2],
                        offset = entryOffset + item.range.first,
                    )
                }
            } else {
                checkBody(context, stringsXml, xml, name, body, entryOffset)
            }
        }
    }

    private fun checkBody(
        context: Context,
        stringsXml: File,
        xml: String,
        name: String,
        body: String,
        offset: Int,
    ) {
        val seenIds = mutableSetOf<String>()
        for (xm in XLIFF_REGEX.findAll(body)) {
            val xa = xm.groupValues[1].ifEmpty { xm.groupValues[2] }
            val id = ID_ATTR.find(xa)?.groupValues?.get(1)?.trim()
            val ex = EXAMPLE_ATTR.find(xa)?.groupValues?.get(1)?.trim()
            if (id.isNullOrEmpty() || ex.isNullOrEmpty()) {
                context.report(
                    ISSUE,
                    Location.create(stringsXml, xml, offset, (offset + 40).coerceAtMost(xml.length)),
                    "String '$name' has an <xliff:g> tag missing a non-blank id or example attribute.",
                )
            } else if (!seenIds.add(id)) {
                context.report(
                    ISSUE,
                    Location.create(stringsXml, xml, offset, (offset + 40).coerceAtMost(xml.length)),
                    "String '$name' reuses <xliff:g id=\"$id\"> twice; give each placeholder a distinct semantic id.",
                )
            }
        }
        val withoutXliff = XLIFF_REGEX.replace(body, "")
        val bare = FORMAT_SPEC_REGEX.findAll(withoutXliff).map { it.value }.toList()
        if (bare.isNotEmpty()) {
            context.report(
                ISSUE,
                Location.create(stringsXml, xml, offset, (offset + 40).coerceAtMost(xml.length)),
                "String '$name' has bare format placeholder(s) ${bare.joinToString(", ")}. " +
                    "Wrap every placeholder in <xliff:g id=\"<name>\" example=\"<sample>\">...</xliff:g> " +
                    "(and declare xmlns:xliff=\"urn:oasis:names:tc:xliff:document:1.2\" on <resources>) " +
                    "so git.maproj.org/translate renders a named chip instead of raw printf syntax.",
            )
        }
    }

    companion object {
        private val visitedFiles = ConcurrentHashMap.newKeySet<String>()

        private val ENTRY_REGEX = Regex(
            """<(string|plurals)\s([^>]*)>(.*?)</\1>""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        )
        private val ITEM_REGEX = Regex(
            """<item\s+quantity="([^"]+)"[^>]*>(.*?)</item>""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        )
        private val XLIFF_REGEX = Regex(
            """<xliff:g\b([^>]*)>.*?</xliff:g>|<xliff:g\b([^>]*)/>""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        )
        private val FORMAT_SPEC_REGEX = Regex(
            """%(?!%)(?:\d+\$)?[-+#,0(]*\d*(?:\.\d+)?[a-zA-Z]""",
        )
        private val NAME_ATTR = Regex("""\bname\s*=\s*"([^"]+)"""")
        private val NON_TRANSLATABLE = Regex("""\btranslatable\s*=\s*"false"""")
        private val NON_FORMATTED = Regex("""\bformatted\s*=\s*"false"""")
        private val ID_ATTR = Regex("""\bid\s*=\s*"([^"]*)"""")
        private val EXAMPLE_ATTR = Regex("""\bexample\s*=\s*"([^"]*)"""")
        private val COMMENT_REGEX = Regex("""<!--(.*?)-->""", setOf(RegexOption.DOT_MATCHES_ALL))
        private val EXCEPTION_MARKER = Regex("""STRING\s+SCREENSHOT\s+EXCEPTION\s*:""")

        internal fun resetVisitedForTests() {
            visitedFiles.clear()
        }

        val ISSUE: Issue = Issue.create(
            id = "XliffPlaceholder",
            briefDescription = "Every format placeholder in values/strings.xml must be wrapped in <xliff:g id=\"...\" example=\"...\">",
            explanation =
                "Translatable strings in src/main/res/values/strings.xml must wrap every " +
                    "printf-style format specifier (%1\$s, %1\$d, %2\$.1f, ...) in " +
                    "<xliff:g id=\"<semantic_name>\" example=\"<sample>\">...</xliff:g> so " +
                    "git.maproj.org/translate shows translators atomic named chips instead of raw %1\$d syntax.",
            category = Category.I18N,
            priority = 7,
            severity = Severity.ERROR,
            implementation = Implementation(
                XliffPlaceholderDetector::class.java,
                EnumSet.noneOf(Scope::class.java),
            ),
        )
    }
}
