package com.vayunmathur.lint

import com.android.tools.lint.checks.infrastructure.LintDetectorTest
import com.android.tools.lint.checks.infrastructure.TestMode
import com.android.tools.lint.detector.api.Detector
import com.android.tools.lint.detector.api.Issue

class XliffPlaceholderDetectorTest : LintDetectorTest() {
    override fun getDetector(): Detector = XliffPlaceholderDetector()

    override fun getIssues(): List<Issue> = listOf(XliffPlaceholderDetector.ISSUE)

    override fun setUp() {
        super.setUp()
        XliffPlaceholderDetector.resetVisitedForTests()
    }

    fun testWrappedXliffAndEscapedPercentPass() {
        lint()
            .files(
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources xmlns:xliff="urn:oasis:names:tc:xliff:document:1.2">
                        <string name="greeting">Hello <xliff:g id="user" example="Alex">%1${'$'}s</xliff:g> (100%%)</string>
                        <string name="non_tx" translatable="false">Raw %1${'$'}d ok</string>
                        <string name="non_fmt" formatted="false">Raw %s literal</string>
                        <plurals name="items">
                            <item quantity="one"><xliff:g id="count" example="1">%1${'$'}d</xliff:g> item</item>
                            <item quantity="other"><xliff:g id="count" example="5">%1${'$'}d</xliff:g> items</item>
                        </plurals>
                    </resources>
                    """.trimIndent(),
                ),
            )
            .run()
            .expectClean()
    }

    fun testBareFormatSpecifierFails() {
        lint()
            .files(
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources>
                        <string name="updates">Update all (%1${'$'}d)</string>
                    </resources>
                    """.trimIndent(),
                ),
            )
            .skipTestModes(TestMode.SUPPRESSIBLE)
            .run()
            .expectErrorCount(1)
    }

    fun testXliffMissingExampleOrDuplicateIdFails() {
        lint()
            .files(
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources xmlns:xliff="urn:oasis:names:tc:xliff:document:1.2">
                        <string name="no_ex"><xliff:g id="count">%1${'$'}d</xliff:g></string>
                        <string name="dup_id"><xliff:g id="n" example="1">%1${'$'}d</xliff:g> / <xliff:g id="n" example="2">%2${'$'}d</xliff:g></string>
                    </resources>
                    """.trimIndent(),
                ),
            )
            .skipTestModes(TestMode.SUPPRESSIBLE)
            .run()
            .expectErrorCount(2)
    }

    fun testRawFormatSpecifierInCommentFails() {
        lint()
            .files(
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources xmlns:xliff="urn:oasis:names:tc:xliff:document:1.2">
                        <!-- Button label: %1${'$'}d is the count. -->
                        <string name="updates">Update all (<xliff:g id="count" example="3">%1${'$'}d</xliff:g>)</string>
                    </resources>
                    """.trimIndent(),
                ),
            )
            .skipTestModes(TestMode.SUPPRESSIBLE)
            .run()
            .expectErrorCount(1)
    }
}
