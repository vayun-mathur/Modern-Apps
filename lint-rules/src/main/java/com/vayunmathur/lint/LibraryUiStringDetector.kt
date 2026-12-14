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
 * App code must not use the shared strings in `:library:ui`.
 *
 * `library/ui/src/main/res/values/strings.xml` is the wording of the shared
 * components themselves — the dialogs, scaffolds, editors and game chrome
 * that live in that module. When an app screen borrows one of those entries
 * (`UiR.string.cancel`, `LibraryUiR.string.search`, a fully-qualified
 * `com.vayunmathur.library.ui.R.string.…`, or a bare `R.string.…` that only
 * resolves because the library resource was merged into the app), the app's
 * sentence and the library component's sentence become one translation unit.
 * The same English word in two contexts often needs two different words in
 * another language ("Save" for a document vs. "Save" for a setting, "Home"
 * for a house vs. the home button), and a shared entry can only ever carry
 * one translation, so one of the two screens is wrong in every locale.
 *
 * Fix: declare the string in the app's own `src/main/res/values/strings.xml`
 * (copying the current wording and translations as the starting point, with
 * a comment naming this app's screen and context) and reference the app's own
 * `R`. The shared component keeps its library string; the app screen now owns
 * its wording and its translations can diverge as its context requires.
 *
 * Scope: every `com.vayunmathur.*` package outside `com.vayunmathur.library.*`.
 * The shared libraries are exempt — `library/ui` components use their own
 * strings, and the other library modules render no app screens. There is no
 * exception marker: giving the app its own entry is always possible, so a
 * borrow is never the only option.
 *
 * The scan runs from disk in [afterCheckProject], like
 * [FixtureDeterminismDetector]: it has to compare each reference against two
 * resource files (the library's strings and the module's own strings), which
 * are not part of the analysed sources, and it also covers layout XML and
 * test/screenshot sources that lint does not visit as code.
 */
class LibraryUiStringDetector : Detector(), SourceCodeScanner {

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
        val projectDir = context.project.dir
        if (isLibraryUiModule(projectDir)) return
        val libraryStrings = libraryStringNames(projectDir) ?: emptySet()
        val ownStrings = ownStringNames(projectDir)
        val reported = reportedSetFor(context.driver)

        for (rootName in SOURCE_SETS) {
            val root = File(projectDir, rootName)
            if (!root.isDirectory) continue
            root.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                .forEach { scanCodeFile(context, it, libraryStrings, ownStrings, reported) }
        }
        val resRoot = File(projectDir, "src/main/res")
        if (resRoot.isDirectory) {
            resRoot.walkTopDown()
                .filter { it.isFile && it.extension == "xml" }
                .forEach { scanLayoutFile(context, it, libraryStrings, ownStrings, reported) }
        }
    }

    private fun scanCodeFile(
        context: Context,
        file: File,
        libraryStrings: Set<String>,
        ownStrings: Set<String>,
        reported: MutableSet<String>,
    ) {
        val raw = file.readText()
        // Package gate: shared libraries are exempt. Files with no package
        // (scripts, generated stubs in tests) carry no app UI and are skipped.
        val packageName = PACKAGE.find(raw)?.groupValues?.get(1) ?: return
        if (!packageName.startsWith(APP_PACKAGE_PREFIX)) return
        if (packageName.startsWith(LIBRARY_PACKAGE_PREFIX)) return

        val cleaned = FixtureDeterminismDetector.stripCommentsAndStrings(raw)
        val aliases = libraryRAliases(cleaned)

        for (match in EXPLICIT_REFERENCE.findAll(cleaned)) {
            val alias = match.groupValues[1]
            if (alias !in aliases && alias !in DEFAULT_LIBRARY_ALIASES) continue
            report(context, file, raw, match, match.groupValues[3], reported)
        }
        for (match in FULLY_QUALIFIED_REFERENCE.findAll(cleaned)) {
            report(context, file, raw, match, match.groupValues[2], reported)
        }
        // Bare `R.string.…`: a borrow only when this module does not declare
        // the name itself. A same-named app entry overrides the library one
        // at merge time and is exactly the fix this rule asks for.
        for (match in BARE_REFERENCE.findAll(cleaned)) {
            val name = match.groupValues[2]
            if (name !in libraryStrings || name in ownStrings) continue
            report(context, file, raw, match, name, reported)
        }
    }

    private fun scanLayoutFile(
        context: Context,
        file: File,
        libraryStrings: Set<String>,
        ownStrings: Set<String>,
        reported: MutableSet<String>,
    ) {
        val raw = file.readText()
        for (match in XML_REFERENCE.findAll(raw)) {
            val name = match.groupValues[1]
            if (name !in libraryStrings || name in ownStrings) continue
            if (!reported.add("${file.absolutePath}:${match.range.first}:$name")) continue
            context.report(
                ISSUE,
                Location.create(file, raw, match.range.first, match.range.last + 1),
                message(name),
            )
        }
    }

    private fun report(
        context: Context,
        file: File,
        raw: String,
        match: MatchResult,
        name: String,
        reported: MutableSet<String>,
    ) {
        if (!reported.add("${file.absolutePath}:${match.range.first}:$name")) return
        context.report(
            ISSUE,
            Location.create(file, raw, match.range.first, match.range.last + 1),
            message(name),
        )
    }

    private fun message(name: String): String =
        "Do not use `:library:ui` string `$name` in app UI: that entry is the shared " +
            "component's wording, so this screen and that component share one translation " +
            "even where their contexts need different words. Declare `$name` in this " +
            "module's own `src/main/res/values/strings.xml` (copy the current wording as " +
            "the starting point, with a comment naming this screen's context) and use this " +
            "module's own `R.string.$name`."

    companion object {
        private const val APP_PACKAGE_PREFIX = "com.vayunmathur."
        private const val LIBRARY_PACKAGE_PREFIX = "com.vayunmathur.library"

        private val SOURCE_SETS = listOf("src/main", "src/test", "src/screenshotTest")

        private val PACKAGE = Regex("""(?m)^\s*package\s+([\w.]+)""")
        private val LIBRARY_R_IMPORT =
            Regex("""import\s+com\.vayunmathur\.library\.ui\.R(?:\s+as\s+(\w+))?""")
        private val DEFAULT_LIBRARY_ALIASES = setOf("UiR", "LibraryUiR")

        private val EXPLICIT_REFERENCE =
            Regex("""\b(\w+)\s*\.\s*(string|plurals)\s*\.\s*(\w+)""")
        private val FULLY_QUALIFIED_REFERENCE =
            Regex("""com\.vayunmathur\.library\.ui\.R\s*\.\s*(string|plurals)\s*\.\s*(\w+)""")
        private val BARE_REFERENCE =
            Regex("""(?<![\w.])R\s*\.\s*(string|plurals)\s*\.\s*(\w+)""")
        private val XML_REFERENCE = Regex("""@(?:string|plurals)/(\w+)""")
        private val STRING_NAME = Regex("<(?:string|plurals)\\s+name=\"([^\"]+)\"")

        /**
         * Per-LintDriver dedup, as in [FixtureDeterminismDetector]: lint may
         * instantiate this detector once per scope/dependency project.
         */
        private val reportedByDriver =
            Collections.synchronizedMap(WeakHashMap<LintDriver, MutableSet<String>>())

        private fun reportedSetFor(driver: LintDriver): MutableSet<String> =
            synchronized(reportedByDriver) {
                reportedByDriver.getOrPut(driver) { ConcurrentHashMap.newKeySet() }
            }

        internal fun libraryRAliases(source: String): Set<String> =
            LIBRARY_R_IMPORT.findAll(source).mapNotNull { it.groupValues[1].ifEmpty { null } }.toSet()

        /** True when [projectDir] is the `:library:ui` module itself. */
        internal fun isLibraryUiModule(projectDir: File): Boolean {
            val path = projectDir.path.replace('\\', '/').trimEnd('/')
            return path.endsWith("/library/ui") || path == "library/ui"
        }

        /**
         * Names declared by `:library:ui`, found by walking up from the
         * module under test to the repo root (modules nest at most a few
         * levels: `games/chess`, `watch-faces/…`), or directly under the
         * project dir for a synthetic project that contains the library.
         */
        internal fun libraryStringNames(projectDir: File): Set<String>? {
            var dir: File? = projectDir.absoluteFile
            while (dir != null) {
                val candidate = File(dir, "library/ui/src/main/res/values/strings.xml")
                if (candidate.isFile) return parseStringNames(candidate)
                dir = dir.parentFile
            }
            return null
        }

        /** Names this module declares itself under `src/main/res`. */
        internal fun ownStringNames(projectDir: File): Set<String> {
            val resDir = File(projectDir, "src/main/res")
            if (!resDir.isDirectory) return emptySet()
            val names = mutableSetOf<String>()
            resDir.listFiles().orEmpty()
                .filter { it.isDirectory && it.name == "values" }
                .flatMap { it.listFiles().orEmpty().filter { f -> f.extension == "xml" } }
                .forEach { names += parseStringNames(it) }
            return names
        }

        internal fun parseStringNames(file: File): Set<String> =
            STRING_NAME.findAll(file.readText()).map { it.groupValues[1] }.toSet()

        val ISSUE: Issue = Issue.create(
            id = "LibraryUiString",
            briefDescription = "App UI uses a `:library:ui` string; apps must declare their own strings",
            explanation = """
                The strings in `:library:ui` are the wording of the shared \
                components themselves. An app screen that references one — via \
                `UiR`/`LibraryUiR`, a fully-qualified `library.ui.R`, or a bare \
                `R.string.…` that only resolves through the merged library \
                resource — shares that entry's single translation with the \
                shared component, even where the two contexts need different \
                words in another language. Declare the string in the app \
                module's own `src/main/res/values/strings.xml` (copying the \
                current wording and translations as the starting point, with a \
                comment naming the app screen's context) and reference the \
                app's own `R`. Shared library packages \
                (`com.vayunmathur.library.*`) are exempt: their components use \
                their own strings. There is no exception marker — an app entry \
                is always possible.
                """.trimIndent(),
            category = Category.CORRECTNESS,
            priority = 6,
            severity = Severity.ERROR,
            implementation = Implementation(
                LibraryUiStringDetector::class.java,
                Scope.JAVA_FILE_SCOPE,
            ),
        )
    }
}
