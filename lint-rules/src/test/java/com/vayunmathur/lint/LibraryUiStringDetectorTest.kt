package com.vayunmathur.lint

import com.android.tools.lint.checks.infrastructure.LintDetectorTest
import com.android.tools.lint.checks.infrastructure.TestFile
import com.android.tools.lint.checks.infrastructure.TestFiles.kotlin
import com.android.tools.lint.checks.infrastructure.TestMode
import com.android.tools.lint.checks.infrastructure.TestFiles.xml
import com.android.tools.lint.detector.api.Detector
import com.android.tools.lint.detector.api.Issue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class LibraryUiStringDetectorTest : LintDetectorTest() {

    override fun getDetector(): Detector = LibraryUiStringDetector()

    override fun getIssues(): List<Issue> = listOf(LibraryUiStringDetector.ISSUE)

    @Test
    fun aliasedLibraryStringIsFlagged() {
        lint().files(LIBRARY_STRINGS, kotlin(
            "src/main/java/com/vayunmathur/example/ui/Test.kt",
            """
            package com.vayunmathur.example.ui
            import com.vayunmathur.library.ui.R as UiR
            val label = UiR.string.cancel
            """.trimIndent(),
        )).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }

    @Test
    fun customAliasedLibraryStringIsFlagged() {
        lint().files(LIBRARY_STRINGS, kotlin(
            "src/main/java/com/vayunmathur/example/ui/Test.kt",
            """
            package com.vayunmathur.example.ui
            import com.vayunmathur.library.ui.R as LibraryR
            val label = LibraryR.string.search
            """.trimIndent(),
        )).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }

    @Test
    fun fullyQualifiedLibraryStringIsFlagged() {
        lint().files(LIBRARY_STRINGS, kotlin(
            "src/main/java/com/vayunmathur/example/ui/Test.kt",
            """
            package com.vayunmathur.example.ui
            val label = com.vayunmathur.library.ui.R.string.cancel
            """.trimIndent(),
        )).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }

    @Test
    fun bareLibraryStringWithoutOwnEntryIsFlagged() {
        lint().files(LIBRARY_STRINGS, kotlin(
            "src/main/java/com/vayunmathur/example/ui/Test.kt",
            """
            package com.vayunmathur.example.ui
            import com.vayunmathur.example.R
            val label = R.string.cancel
            """.trimIndent(),
        )).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }

    @Test
    fun bareStringWithOwnEntryIsClean() {
        lint().files(LIBRARY_STRINGS, OWN_STRINGS, kotlin(
            "src/main/java/com/vayunmathur/example/ui/Test.kt",
            """
            package com.vayunmathur.example.ui
            import com.vayunmathur.example.R
            val label = R.string.cancel
            """.trimIndent(),
        )).testModes(TestMode.DEFAULT).run().expectClean()
    }

    @Test
    fun ownOnlyStringIsClean() {
        lint().files(LIBRARY_STRINGS, OWN_STRINGS, kotlin(
            "src/main/java/com/vayunmathur/example/ui/Test.kt",
            """
            package com.vayunmathur.example.ui
            import com.vayunmathur.example.R
            val label = R.string.my_screen_title
            """.trimIndent(),
        )).testModes(TestMode.DEFAULT).run().expectClean()
    }

    @Test
    fun libraryPackageIsExempt() {
        lint().files(LIBRARY_STRINGS, kotlin(
            "src/main/java/com/vayunmathur/example/ui/Test.kt",
            """
            package com.vayunmathur.library.ui
            val label = R.string.cancel
            """.trimIndent(),
        )).testModes(TestMode.DEFAULT).run().expectClean()
    }

    @Test
    fun commentedOutReferenceIsClean() {
        lint().files(LIBRARY_STRINGS, kotlin(
            "src/main/java/com/vayunmathur/example/ui/Test.kt",
            """
            package com.vayunmathur.example.ui
            import com.vayunmathur.library.ui.R as UiR
            // val label = UiR.string.cancel
            val label = 1
            """.trimIndent(),
        )).testModes(TestMode.DEFAULT).run().expectClean()
    }

    @Test
    fun layoutLibraryStringWithoutOwnEntryIsFlagged() {
        lint().files(LIBRARY_STRINGS, xml(
            "src/main/res/layout/screen.xml",
            """
            <TextView xmlns:android="http://schemas.android.com/apk/res/android"
                android:text="@string/cancel" />
            """.trimIndent(),
        )).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }

    companion object {
        private val LIBRARY_STRINGS: TestFile = xml(
            "library/ui/src/main/res/values/strings.xml",
            """
            <resources>
                <string name="cancel">Cancel</string>
                <string name="search">Search</string>
            </resources>
            """.trimIndent(),
        )

        private val OWN_STRINGS: TestFile = xml(
            "src/main/res/values/strings.xml",
            """
            <resources>
                <string name="cancel">Cancel</string>
                <string name="my_screen_title">Title</string>
            </resources>
            """.trimIndent(),
        )
    }
}
