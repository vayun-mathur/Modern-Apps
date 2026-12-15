package com.vayunmathur.lint

import com.android.tools.lint.checks.infrastructure.LintDetectorTest.kotlin
import com.android.tools.lint.checks.infrastructure.LintDetectorTest.xml
import com.android.tools.lint.checks.infrastructure.TestFiles.bytes
import com.android.tools.lint.checks.infrastructure.TestFiles.source
import com.android.tools.lint.checks.infrastructure.TestLintTask.lint
import com.android.tools.lint.checks.infrastructure.TestMode
import org.junit.Test

class StringScreenshotCoverageDetectorTest {

    private val dummyMain = kotlin(
        "src/main/java/com/vayunmathur/demo/Main.kt",
        """
        package com.vayunmathur.demo
        class Main
        """.trimIndent(),
    )

    private val dummyPreview = kotlin(
        "src/screenshotTest/kotlin/com/vayunmathur/demo/MetadataPreviews.kt",
        """
        package com.vayunmathur.demo
        class MetadataPreviews
        """.trimIndent(),
    )

    private val dummyPng = bytes(
        "metadata_data/photos/demo/phone/1.png",
        byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()),
    )

    @Test
    fun coveredStringsPassCleanly() {
        lint()
            .files(
                dummyMain,
                dummyPreview,
                dummyPng,
                source(
                    "metadata_data/photos/demo/strings.json",
                    """
                    {
                      "hello": [
                        {"shot": "phone/1.png", "preview": "1-main", "box": [10, 20, 100, 40], "img_size": [1080, 2340]}
                      ]
                    }
                    """.trimIndent(),
                ),
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources>
                        <!-- Greeting on main screen -->
                        <string name="hello">Hello</string>
                        <string name="internal_id" translatable="false">abc</string>
                        <!-- App launcher label -->
                        <!-- STRING SCREENSHOT EXCEPTION: AndroidManifest launcher label -->
                        <string name="app_name">Demo</string>
                    </resources>
                    """.trimIndent(),
                ),
            )
            .issues(StringScreenshotCoverageDetector.ISSUE)
            .testModes(TestMode.DEFAULT)
            .run()
            .expectClean()
    }

    @Test
    fun missingStringIsFlagged() {
        lint()
            .files(
                dummyMain,
                dummyPreview,
                dummyPng,
                source(
                    "metadata_data/photos/demo/strings.json",
                    """
                    {
                      "hello": [
                        {"shot": "phone/1.png", "preview": "1-main", "box": [10, 20, 100, 40]}
                      ]
                    }
                    """.trimIndent(),
                ),
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources>
                        <string name="hello">Hello</string>
                        <string name="orphan">Orphan</string>
                    </resources>
                    """.trimIndent(),
                ),
            )
            .issues(StringScreenshotCoverageDetector.ISSUE)
            .testModes(TestMode.DEFAULT)
            .run()
            .expectErrorCount(1)
    }

    @Test
    fun zeroBoxOrMissingPngIsFlagged() {
        lint()
            .files(
                dummyMain,
                dummyPreview,
                dummyPng,
                source(
                    "metadata_data/photos/demo/strings.json",
                    """
                    {
                      "zero_box": [
                        {"shot": "phone/1.png", "preview": "1-main", "box": [10, 20, 0, 40]}
                      ],
                      "missing_png": [
                        {"shot": "phone/9.png", "preview": "9-gone", "box": [10, 20, 100, 40]}
                      ]
                    }
                    """.trimIndent(),
                ),
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources>
                        <string name="zero_box">Zero</string>
                        <string name="missing_png">Gone</string>
                    </resources>
                    """.trimIndent(),
                ),
            )
            .issues(StringScreenshotCoverageDetector.ISSUE)
            .testModes(TestMode.DEFAULT)
            .run()
            .expectErrorCount(2)
    }

    @Test
    fun staleOrBlankExceptionIsFlagged() {
        lint()
            .files(
                dummyMain,
                dummyPreview,
                dummyPng,
                source(
                    "metadata_data/photos/demo/strings.json",
                    """
                    {
                      "covered": [
                        {"shot": "phone/1.png", "preview": "1-main", "box": [10, 20, 100, 40]}
                      ]
                    }
                    """.trimIndent(),
                ),
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources>
                        <!-- STRING SCREENSHOT EXCEPTION: no longer needed -->
                        <string name="covered">Covered</string>
                        <!-- STRING SCREENSHOT EXCEPTION:    -->
                        <string name="blank_reason">Blank</string>
                    </resources>
                    """.trimIndent(),
                ),
            )
            .issues(StringScreenshotCoverageDetector.ISSUE)
            .testModes(TestMode.DEFAULT)
            .run()
            .expectErrorCount(2)
    }

    @Test
    fun moduleWithoutScreenshotTestIsSkipped() {
        lint()
            .files(
                dummyMain,
                xml(
                    "src/main/res/values/strings.xml",
                    """
                    <resources>
                        <string name="lib_only">Library text</string>
                    </resources>
                    """.trimIndent(),
                ),
            )
            .issues(StringScreenshotCoverageDetector.ISSUE)
            .testModes(TestMode.DEFAULT)
            .run()
            .expectClean()
    }
}
