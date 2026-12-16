package com.vayunmathur.lint

import com.android.tools.lint.checks.infrastructure.LintDetectorTest
import com.android.tools.lint.checks.infrastructure.TestMode
import com.android.tools.lint.detector.api.Detector
import com.android.tools.lint.detector.api.Issue

class StringCategoryDetectorTest : LintDetectorTest() {
    override fun getDetector(): Detector = StringCategoryDetector()

    override fun getIssues(): List<Issue> = listOf(StringCategoryDetector.ISSUE)

    override fun setUp() {
        super.setUp()
        StringCategoryDetector.resetVisitedForTests()
    }

    fun testValidCategoriesPass() {
        lint()
            .files(
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources>
                        <string name="save">Save</string>
                        <!-- STRING CATEGORY: tts -->
                        <string name="tts_now">Now, turn left</string>
                        <!-- STRING CATEGORY: accessibility -->
                        <string name="cd_close">Close</string>
                    </resources>
                    """.trimIndent(),
                ),
            )
            .run()
            .expectClean()
    }

    fun testInvalidAndOrphanedCategoriesFail() {
        lint()
            .files(
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources>
                        <!-- STRING CATEGORY: audio -->
                        <string name="bad">Bad</string>
                        <!-- STRING CATEGORY: tts -->
                    </resources>
                    """.trimIndent(),
                ),
            )
            .skipTestModes(TestMode.SUPPRESSIBLE)
            .run()
            .expectErrorCount(2)
    }
}
