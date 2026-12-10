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
 * Fixture data must be deterministic: no relative-to-now timestamps and no
 * unseeded randomness in `src/test` or `src/screenshotTest`.
 *
 * A screenshot fixture that reads `Clock.System.now()` renders a different
 * golden every day; a unit-test fixture seeded from the wall clock or an
 * unseeded `Random` flakes or drifts the same way. Both source sets are
 * scanned from disk in [afterCheckProject] rather than from the visited
 * sources — like [RouteScreenshotCoverageDetector], because
 * `src/screenshotTest` is a screenshot-test source set, not a lint-analysed
 * one, so its files are not guaranteed a visit.
 *
 * Banned (in fixture code):
 *  - `Clock.System.now()`, `LocalDate.now()`, `LocalDateTime.now()`,
 *    `Instant.now()`, `System.currentTimeMillis()` — relative-to-now values.
 *  - `Random()` / `java.util.Random()` with no seed, `Random.Default`, and
 *    `UUID.randomUUID()` — unseeded randomness. `Random(<seed>)` is fine.
 *
 * Precision choices (deliberate; these are not fixtures):
 *  - Comments and string literals are stripped before matching, so a KDoc
 *    sentence mentioning `Clock.System.now()` is not a violation.
 *  - In `src/test` only, the recognised time-*control* idioms are out of
 *    scope: deadline/timeout polling (`deadline = System.currentTimeMillis()
 *    + …`, `while (System.currentTimeMillis() < deadline)`, pump/await-until
 *    helpers), elapsed-time measurement (a `started`/`before` stamp later
 *    subtracted, or a subtraction on the same line), and freshness assertions
 *    (`assertTrue(ts <= System.currentTimeMillis())`). They read the clock to
 *    bound or verify real time, never to build fixture data. Screenshot
 *    fixtures get no such exemption: a preview must never read the clock.
 *  - `SecureRandom` is out of scope: cryptographic test fakes
 *    (e.g. `FakeAndroidKeyStore`) must draw real key material; no assertion
 *    may depend on its bytes.
 *
 * Fix: replace the value with a named fixed constant (e.g.
 * `private val FIXED_NOW = Instant.fromEpochMilliseconds(1_768_651_200_000L)`)
 * so the fixture reads as data. Code that genuinely must seed relative to
 * the system-under-test's own real clock (a repository that stamps "now"
 * internally, where a fixed past timestamp would turn fresh data stale)
 * opts out per file with:
 * `// FIXTURE RELATIVE-TIME EXCEPTION: <reason>`.
 */
class FixtureDeterminismDetector : Detector(), SourceCodeScanner {

    override fun getApplicableUastTypes(): List<Class<out UElement>> =
        listOf(UFile::class.java)

    override fun createUastHandler(context: JavaContext): UElementHandler =
        object : UElementHandler() {
            override fun visitFile(node: UFile) {
                // Nothing to collect per file: the scan runs from disk in
                // afterCheckProject (see class KDoc).
            }
        }

    override fun afterCheckProject(context: Context) {
        for (rootName in SOURCE_SETS) {
            val root = File(context.project.dir, rootName)
            if (!root.isDirectory) continue
            val screenshot = rootName.contains(SHOT_MARKER)
            root.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                .forEach { scanFile(context, it, screenshot) }
        }
    }

    private fun scanFile(context: Context, file: File, screenshot: Boolean) {
        val raw = file.readText()
        if (hasExceptionMarkerInComments(raw)) return
        val cleaned = stripCommentsAndStrings(raw)
        var lineStart = 0
        while (lineStart <= cleaned.length) {
            val nl = cleaned.indexOf('\n', lineStart)
            val lineEnd = if (nl < 0) cleaned.length else nl
            val lineWithoutCr =
                if (lineEnd > lineStart && cleaned[lineEnd - 1] == '\r') {
                    cleaned.substring(lineStart, lineEnd - 1)
                } else {
                    cleaned.substring(lineStart, lineEnd)
                }
            checkLine(context, file, raw, lineWithoutCr, lineStart, screenshot)
            if (nl < 0) break
            lineStart = nl + 1
        }
    }

    private fun checkLine(
        context: Context,
        file: File,
        raw: String,
        line: String,
        lineStart: Int,
        screenshot: Boolean,
    ) {
        if (line.isBlank()) return
        if (!screenshot && isTimeControlIdiom(line)) return
        val reported = reportedSetFor(context.driver)
        for ((label, pattern) in BANNED) {
            for (match in pattern.findAll(line)) {
                val start = lineStart + match.range.first
                if (!reported.add("${file.absolutePath}:$start:$label")) continue
                context.report(
                    ISSUE,
                    Location.create(file, raw, start, start + match.value.length),
                    "Non-deterministic fixture: `$label` reads the wall clock / unseeded " +
                        "randomness, so this fixture changes on every run. Replace it with a " +
                        "named fixed constant (a fixed `Instant`/epoch-millis/date, a seeded " +
                        "`Random(seed)`, or a fixed UUID). Code that must seed relative to the " +
                        "system-under-test's real clock opts out per file with " +
                        "`$EXCEPTION_MARKER <reason>`.",
                )
            }
        }
    }

    companion object {
        const val EXCEPTION_MARKER = "// FIXTURE RELATIVE-TIME EXCEPTION:"

        /**
         * Per-LintDriver dedup set of `(file, start, label)` already reported.
         * Lint instantiates a detector per scope (and per dependency project
         * under `checkDependencies`), so sharing by [LintDriver] suppresses
         * duplicate reports within one lint invocation while resetting cleanly
         * across runs in the same Gradle daemon and staying thread-safe under
         * parallel workers.
         */
        private val reportedByDriver =
            Collections.synchronizedMap(WeakHashMap<LintDriver, MutableSet<String>>())

        private fun reportedSetFor(driver: LintDriver): MutableSet<String> =
            synchronized(reportedByDriver) {
                reportedByDriver.getOrPut(driver) { ConcurrentHashMap.newKeySet() }
            }

        private val SOURCE_SETS = listOf("src/test", "src/screenshotTest")
        private const val SHOT_MARKER = "screenshotTest"

        /** Banned call shapes, matched against comment/string-stripped source. */
        private val BANNED: List<Pair<String, Regex>> = listOf(
            "Clock.System.now()" to Regex("""Clock\s*\.\s*System\s*\.\s*now\s*\("""),
            "LocalDateTime.now()" to Regex("""(?<!\w)LocalDateTime\s*\.\s*now\s*\("""),
            "LocalDate.now()" to Regex("""(?<!\w)LocalDate\s*\.\s*now\s*\("""),
            "Instant.now()" to Regex("""(?<!\w)Instant\s*\.\s*now\s*\("""),
            "System.currentTimeMillis()" to Regex("""System\s*\.\s*currentTimeMillis\s*\("""),
            "UUID.randomUUID()" to Regex("""UUID\s*\.\s*randomUUID\s*\("""),
            "Random() unseeded" to Regex(
                """(?:(?<!\w)(?:java\s*\.\s*util|kotlin\s*\.\s*random)\s*\.\s*|(?<![\w.]))Random\s*\(\s*\)|(?<!\w)Random\s*\.\s*Default\b"""
            ),
        )

        private val DEADLINE_WORDS = listOf("deadline", "pumpmainuntil", "await", "until(")
        private val ELAPSED_STARTERS =
            Regex("""\bval\s+(start|started|before|t0|begin|elapsed)\w*\s*=""")

        /**
         * The non-fixture time-control idioms of `src/test` (see class KDoc):
         * deadline/timeout polling, elapsed measurement, freshness asserts.
         * Line-based by design — a banned call spread over a statement that
         * only becomes a deadline several lines later is reported, and the
         * file marker is the escape for that rare shape.
         */
        internal fun isTimeControlIdiom(line: String): Boolean {
            val lower = line.lowercase()
            if (DEADLINE_WORDS.any { it in lower }) return true
            val trimmed = line.trimStart()
            if (trimmed.startsWith("while") || trimmed.startsWith("if (") || trimmed.startsWith("if(")) return true
            if ("assert" in lower || "check(" in lower || "require(" in lower) return true
            if (ELAPSED_STARTERS.containsMatchIn(line)) return true
            // Elapsed subtraction on one line: `now() - started` or
            // `started - now()` (an identifier on the other side). A numeric
            // offset (`now() - 60_000L`, `now() - 10.minutes`) is a
            // relative-to-now fixture value, not a measurement: still banned.
            return BANNED.any { (_, p) ->
                p.findAll(line).any { m ->
                    val after = line.substring(m.range.last + 1).trimStart()
                        .removePrefix(")").trimStart()
                    val before = line.substring(0, m.range.first).trimEnd()
                    (after.startsWith("-") && after.drop(1).trimStart().firstOrNull()?.isDigit() == false) ||
                        (before.endsWith("-") && before.dropLast(1).trimEnd().lastOrNull()?.isDigit() == false)
                }
            }
        }

        /**
         * True only when [EXCEPTION_MARKER] appears inside an actual `//` or
         * `/* */` comment — a string literal containing the marker never opts
         * the file out.
         */
        internal fun hasExceptionMarkerInComments(text: String): Boolean {
            if (!text.contains(EXCEPTION_MARKER)) return false
            var i = 0
            while (i < text.length) {
                val c = text[i]
                val next = text.getOrNull(i + 1)
                when {
                    c == '/' && next == '/' -> {
                        val start = i
                        while (i < text.length && text[i] != '\n') i++
                        if (text.substring(start, i).contains(EXCEPTION_MARKER)) return true
                    }
                    c == '/' && next == '*' -> {
                        val start = i
                        var depth = 1
                        i += 2
                        while (i < text.length && depth > 0) {
                            when {
                                text[i] == '/' && text.getOrNull(i + 1) == '*' -> { depth++; i += 2 }
                                text[i] == '*' && text.getOrNull(i + 1) == '/' -> { depth--; i += 2 }
                                else -> i++
                            }
                        }
                        if (text.substring(start, i).contains(EXCEPTION_MARKER)) return true
                    }
                    c == '"' && text.startsWith("\"\"\"", i) -> {
                        i += 3
                        while (i < text.length && !text.startsWith("\"\"\"", i)) i++
                        if (i < text.length) {
                            i += 3
                            while (i < text.length && text[i] == '"') i++
                        }
                    }
                    c == '"' || c == '\'' -> {
                        i++
                        while (i < text.length && text[i] != c && text[i] != '\n') {
                            i += if (text[i] == '\\' && i + 1 < text.length) 2 else 1
                        }
                        if (i < text.length && text[i] == c) i++
                    }
                    else -> i++
                }
            }
            return false
        }

        /**
         * Blank out `//`/`/* */` comments (including Kotlin nested block
         * comments) and string/char literals (including raw `"""` strings),
         * preserving exact character length and newlines so offsets in the
         * cleaned text still map onto the raw file.
         */
        internal fun stripCommentsAndStrings(text: String): String {
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val c = text[i]
                val next = text.getOrNull(i + 1)
                when {
                    c == '/' && next == '/' -> {
                        while (i < text.length && text[i] != '\n') {
                            out.append(if (text[i] == '\r') '\r' else ' ')
                            i++
                        }
                    }
                    c == '/' && next == '*' -> {
                        var depth = 1
                        out.append("  "); i += 2
                        while (i < text.length && depth > 0) {
                            when {
                                text[i] == '/' && text.getOrNull(i + 1) == '*' -> {
                                    depth++
                                    out.append("  "); i += 2
                                }
                                text[i] == '*' && text.getOrNull(i + 1) == '/' -> {
                                    depth--
                                    out.append("  "); i += 2
                                }
                                else -> {
                                    out.append(if (text[i] == '\n' || text[i] == '\r') text[i] else ' ')
                                    i++
                                }
                            }
                        }
                    }
                    c == '"' && text.startsWith("\"\"\"", i) -> {
                        out.append("   "); i += 3
                        while (i < text.length && !text.startsWith("\"\"\"", i)) {
                            out.append(if (text[i] == '\n' || text[i] == '\r') text[i] else ' ')
                            i++
                        }
                        if (i < text.length) {
                            out.append("   "); i += 3
                            while (i < text.length && text[i] == '"') {
                                out.append(' '); i++
                            }
                        }
                    }
                    c == '"' || c == '\'' -> {
                        out.append(' '); i++
                        while (i < text.length && text[i] != c && text[i] != '\n' && text[i] != '\r') {
                            if (text[i] == '\\' && i + 1 < text.length) { out.append("  "); i += 2 }
                            else { out.append(' '); i++ }
                        }
                        if (i < text.length && text[i] == c) { out.append(' '); i++ }
                    }
                    else -> { out.append(c); i++ }
                }
            }
            return out.toString()
        }

        val ISSUE: Issue = Issue.create(
            id = "FixtureDeterminism",
            briefDescription = "Non-deterministic test/screenshot fixture (relative-now or unseeded randomness)",
            explanation = """
                Test and screenshot fixtures must be deterministic. Reading \
                `Clock.System.now()`, `LocalDate.now()`, `LocalDateTime.now()`, \
                `Instant.now()` or `System.currentTimeMillis()`, or drawing from an \
                unseeded `Random()`/`Random.Default`/`UUID.randomUUID()`, makes the \
                fixture a function of when it runs: screenshot goldens drift daily \
                and unit fixtures flake. Use a named fixed constant or a seeded \
                `Random(seed)` instead. In unit tests the time-control idioms \
                (deadline polling, elapsed measurement, freshness assertions) are \
                not fixtures and are not flagged; screenshot fixtures are flagged \
                unconditionally. A file that must seed relative to the \
                system-under-test's real clock opts out with \
                `// FIXTURE RELATIVE-TIME EXCEPTION: <reason>`.
                """.trimIndent(),
            category = Category.CORRECTNESS,
            priority = 6,
            severity = Severity.ERROR,
            implementation = Implementation(
                FixtureDeterminismDetector::class.java,
                Scope.JAVA_FILE_SCOPE,
            ),
        )
    }
}
