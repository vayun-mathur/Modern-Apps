package com.vayunmathur.lint

import com.android.tools.lint.checks.infrastructure.LintDetectorTest
import com.android.tools.lint.checks.infrastructure.TestFiles.kotlin
import com.android.tools.lint.checks.infrastructure.TestMode
import com.android.tools.lint.detector.api.Detector
import com.android.tools.lint.detector.api.Issue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class DirectComposeAnimationStarImportTest : LintDetectorTest() {

    override fun getDetector(): Detector = DirectComposeAnimationDetector()

    override fun getIssues(): List<Issue> = listOf(DirectComposeAnimationDetector.ISSUE)

    @Test
    fun starImportOfComposeAnimationIsFlagged() {
        lint().files(
            kotlin(
                "src/androidx/compose/animation/Stubs.kt",
                """
                package androidx.compose.animation
                fun AnimatedVisibility() {}
                """.trimIndent(),
            ),
            kotlin(
                "src/main/java/com/vayunmathur/example/ui/Screen.kt",
                """
                package com.vayunmathur.example.ui
                import androidx.compose.animation.*
                class Screen
                """.trimIndent(),
            ),
        ).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }

    @Test
    fun starImportOfComposeAnimationCoreIsFlagged() {
        lint().files(
            kotlin(
                "src/androidx/compose/animation/core/Stubs.kt",
                """
                package androidx.compose.animation.core
                fun animateDpAsState() {}
                """.trimIndent(),
            ),
            kotlin(
                "src/main/java/com/vayunmathur/example/ui/Screen.kt",
                """
                package com.vayunmathur.example.ui
                import androidx.compose.animation.core.*
                class Screen
                """.trimIndent(),
            ),
        ).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }

    @Test
    fun imperativeAnimatableImportIsClean() {
        lint().files(
            kotlin(
                "src/androidx/compose/animation/core/Animatable.kt",
                """
                package androidx.compose.animation.core
                class Animatable
                """.trimIndent(),
            ),
            kotlin(
                "src/main/java/com/vayunmathur/example/ui/Screen.kt",
                """
                package com.vayunmathur.example.ui
                import androidx.compose.animation.core.Animatable
                class Screen
                """.trimIndent(),
            ),
        ).testModes(TestMode.DEFAULT).run().expectClean()
    }
}

@RunWith(JUnit4::class)
class PackageStructureEdgeCasesTest : LintDetectorTest() {

    override fun getDetector(): Detector = PackageStructureDetector()

    override fun getIssues(): List<Issue> = listOf(PackageStructureDetector.ISSUE)

    @Test
    fun nonSealedRouteClassMentioningSealedInterfaceInBodyIsFlagged() {
        lint().files(
            kotlin(
                "src/main/java/com/vayunmathur/example/Route.kt",
                """
                package com.vayunmathur.example
                class Route : NavKey {
                    val note = "sealed interface"
                }
                """.trimIndent(),
            ),
        ).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }

    @Test
    fun navigationFunWithNonComposableAnnotationMentioningComposableIsFlagged() {
        lint().files(
            kotlin(
                "src/main/java/com/vayunmathur/example/Navigation.kt",
                """
                package com.vayunmathur.example
                @Suppress("NotComposable")
                fun Navigation() {}
                """.trimIndent(),
            ),
        ).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }

    @Test
    fun widgetReceiverWithSuperstringWidgetNameIsFlagged() {
        lint().files(
            kotlin(
                "src/main/java/com/vayunmathur/example/widget/FooWidget.kt",
                """
                package com.vayunmathur.example.widget
                class FooWidget : MaWidget<String>()
                class OtherReceiver : MaWidgetReceiver<OtherFooWidget>()
                """.trimIndent(),
            ),
        ).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }
}

@RunWith(JUnit4::class)
class ExceptionMarkerBlockCommentTest : LintDetectorTest() {

    override fun getDetector(): Detector = ExceptionMarkerFormatDetector()

    override fun getIssues(): List<Issue> = listOf(ExceptionMarkerFormatDetector.ISSUE)

    @Test
    fun blockCommentMarkerWithOnlyClosingDelimiterIsFlagged() {
        lint().files(
            kotlin(
                """
                package com.vayunmathur.example
                /* // TOAST EXCEPTION: */
                class Screen
                """.trimIndent(),
            ),
        ).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }
}

@RunWith(JUnit4::class)
class WindowInsetsPackageBoundaryTest : LintDetectorTest() {

    override fun getDetector(): Detector = WindowInsetsInReusableComponentDetector()

    override fun getIssues(): List<Issue> = listOf(WindowInsetsInReusableComponentDetector.ISSUE)

    @Test
    fun siblingPackageStartingWithUiPrefixIsClean() {
        lint().files(
            kotlin(
                "src/androidx/compose/foundation/layout/WindowInsetsPadding.kt",
                """
                package androidx.compose.foundation.layout
                fun imePadding() {}
                """.trimIndent(),
            ),
            kotlin(
                "src/main/java/com/vayunmathur/library/uikit/Overlay.kt",
                """
                package com.vayunmathur.library.uikit
                import androidx.compose.foundation.layout.imePadding
                fun Overlay() { imePadding() }
                """.trimIndent(),
            ),
        ).testModes(TestMode.DEFAULT).run().expectClean()
    }
}
