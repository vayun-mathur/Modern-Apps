package com.vayunmathur.education.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.education.domain.Choice
import com.vayunmathur.education.domain.ChoiceAnswer
import com.vayunmathur.education.domain.Exercise
import com.vayunmathur.education.domain.MultipleChoiceQuestion
import com.vayunmathur.education.domain.Prompt
import com.vayunmathur.education.domain.Subject
import com.vayunmathur.education.platform.CourseActions
import com.vayunmathur.education.platform.CourseUiState
import com.vayunmathur.education.platform.CourseUnitRow
import com.vayunmathur.education.platform.HomeActions
import com.vayunmathur.education.platform.HomeCourse
import com.vayunmathur.education.platform.HomeSection
import com.vayunmathur.education.platform.HomeUiState
import com.vayunmathur.education.platform.QuizActions
import com.vayunmathur.education.platform.QuizUiState
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.VideoRef
import com.vayunmathur.education.ui.dialogs.DeadlineDatePickerContent
import com.vayunmathur.library.util.Achievement
import com.vayunmathur.library.util.AchievementStatus
import com.vayunmathur.library.util.rememberNavBackStack

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop/tablet window — comfortably above the 840dp expanded-width threshold. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/**
 * Store listing images for `:education`, rendered from Compose previews instead of from an
 * instrumented test on a device.
 *
 * `./gradlew :education:metadata` renders these and copies the PNGs into
 * `metadata_data/photos/education/`, where `release.sh` picks them up.
 *
 * Four things to keep in mind when editing:
 *
 *  - Order matters, and it comes from the function names. The generated PNG filenames embed
 *    the function name, so `Preview1Catalog`/`Preview2Course`/... sort into listing order.
 *    Renumber the functions if you reorder the listing.
 *  - Everything must be a literal. No content pack is loaded and no database exists here, so
 *    the state below is the whole input — which is also what makes the output reproducible
 *    from a clean checkout. Deadlines are deliberately left out: their chip is worded
 *    relative to today ("Due in 3 days"), which would make the image depend on the clock.
 *  - Each preview needs @PreviewTest as well as @Preview. @Preview alone renders in Studio
 *    but is not collected as a screenshot test, and the build fails with the unhelpful "did
 *    not discover any tests".
 *  - The previews must be members of a class, not top-level functions. Top-level previews
 *    land in a synthetic `…Kt` facade that the screenshot engine silently skips.
 *
 * Rendering goes through the app's real [DynamicTheme] with `darkTheme = true`, matching the
 * `cmd uimode night yes` the old on-device generator used. Material You sources its palette
 * from the device wallpaper, which does not exist here, so these render with the fallback
 * scheme rather than a user's actual accent colour.
 */
class MetadataPreviews {

    @PreviewTest
    @Preview(name = "1-home", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Catalog() {
        DynamicTheme(darkTheme = true) {
            ScholarHomeScreen(
                state = HomeUiState(
                    learnerName = "Ava",
                    streakCount = 12,
                    totalStars = 48,
                    sections = listOf(
                        HomeSection(
                            subject = Subject.MATH,
                            courses = listOf(
                                HomeCourse("course.k-math", "Counting and shapes", 3),
                                HomeCourse("course.grade3-math", "3rd grade math", 6),
                                HomeCourse("course.algebra-basics", "Algebra basics", 5),
                            ),
                        ),
                        HomeSection(
                            subject = Subject.SCIENCE,
                            courses = listOf(
                                HomeCourse("course.grade4-science", "4th grade science", 4),
                                HomeCourse("course.biology", "Biology", 7),
                            ),
                        ),
                        HomeSection(
                            subject = Subject.READING,
                            courses = listOf(
                                HomeCourse("course.grade3-reading", "3rd grade reading", 3),
                            ),
                        ),
                    ),
                ),
                actions = HomeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-course", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Course() {
        DynamicTheme(darkTheme = true) {
            ScholarCourseScreen(
                state = CourseUiState(
                    title = "3rd grade math",
                    description = "Multiplication, division and fractions, plus the measurement " +
                        "skills that build on them.",
                    units = listOf(
                        CourseUnitRow("unit.multiplication", "Multiplication", lessonCount = 4, stars = 3),
                        CourseUnitRow("unit.division", "Division", lessonCount = 3, stars = 3),
                        CourseUnitRow("unit.fractions", "Fractions", lessonCount = 5, stars = 2),
                        CourseUnitRow("unit.area", "Area and perimeter", lessonCount = 3, stars = 1),
                        CourseUnitRow("unit.measurement", "Measurement and data", lessonCount = 4, stars = 0),
                        CourseUnitRow("unit.shapes", "Two-dimensional shapes", lessonCount = 2, stars = 0),
                    ),
                    challenge = Exercise(
                        id = "ex.grade3-challenge",
                        title = "Course challenge",
                        questionIds = emptyList(),
                    ),
                ),
                actions = CourseActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-quiz", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Quiz() {
        // Caught mid-attempt: the second of four questions, answered correctly and checked,
        // so the feedback card and the "Next" button are both on screen.
        val questions = listOf(
            MultipleChoiceQuestion(
                id = "q.mult.array",
                skillId = "skill.mult.intro",
                prompt = Prompt("An array has 2 rows of 5 dots. How many dots?"),
                choices = listOf(Choice("10"), Choice("7"), Choice("25")),
                correctIndex = 0,
                explanation = "2 × 5 = 10.",
            ),
            MultipleChoiceQuestion(
                id = "q.mult.groups",
                skillId = "skill.mult.intro",
                prompt = Prompt("There are 3 baskets with 4 apples each. How many apples in all?"),
                choices = listOf(Choice("7"), Choice("12"), Choice("9"), Choice("34")),
                correctIndex = 1,
                hints = listOf("3 groups of 4 means 4 + 4 + 4."),
                explanation = "3 × 4 = 12.",
            ),
            MultipleChoiceQuestion(
                id = "q.mult.6x7",
                skillId = "skill.mult.facts",
                prompt = Prompt("What is 6 × 7?"),
                choices = listOf(Choice("42"), Choice("36"), Choice("48"), Choice("13")),
                correctIndex = 0,
                explanation = "6 × 7 = 42.",
            ),
            MultipleChoiceQuestion(
                id = "q.mult.double",
                skillId = "skill.mult.facts",
                prompt = Prompt("Doubling a number is the same as multiplying it by what?"),
                choices = listOf(Choice("1"), Choice("2"), Choice("10")),
                correctIndex = 1,
                explanation = "Doubling is multiplying by 2.",
            ),
        )
        DynamicTheme(darkTheme = true) {
            QuizScreen(
                state = QuizUiState(title = "Multiplication practice", questions = questions),
                actions = QuizActions.Noop,
                initialIndex = 1,
                initialChecked = true,
                initialAnswers = mapOf("q.mult.groups" to ChoiceAnswer(1)),
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-k2-quiz", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4K2Quiz() {
        DynamicTheme(darkTheme = true) {
            K2QuizScreen(
                state = QuizUiState(
                    questions = listOf(
                        MultipleChoiceQuestion(
                            id = "q.k.count3",
                            skillId = "skill.k2.count",
                            prompt = Prompt("How many apples? 🍎🍎🍎"),
                            choices = listOf(Choice("2"), Choice("3"), Choice("4"), Choice("5")),
                            correctIndex = 1,
                            explanation = "There are three apples.",
                        ),
                    ),
                ),
                actions = QuizActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview5Expanded() {
        // Medium widths pair the catalog with the course: the units no longer cover
        // the course list, so the listing captures both side by side.
        DynamicTheme(darkTheme = true) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(0.45f)) {
                    ScholarHomeScreen(
                        state = HomeUiState(
                            learnerName = "Ava",
                            streakCount = 12,
                            totalStars = 48,
                            sections = listOf(
                                HomeSection(
                                    subject = Subject.MATH,
                                    courses = listOf(
                                        HomeCourse("course.grade3-math", "3rd grade math", 6),
                                        HomeCourse("course.algebra-basics", "Algebra basics", 5),
                                    ),
                                ),
                                HomeSection(
                                    subject = Subject.SCIENCE,
                                    courses = listOf(
                                        HomeCourse("course.biology", "Biology", 7),
                                    ),
                                ),
                            ),
                        ),
                        actions = HomeActions.Noop,
                    )
                }
                Box(Modifier.weight(0.55f)) {
                    ScholarCourseScreen(
                        state = CourseUiState(
                            title = "3rd grade math",
                            description = "Multiplication, division and fractions.",
                            units = listOf(
                                CourseUnitRow("unit.multiplication", "Multiplication", lessonCount = 4, stars = 3),
                                CourseUnitRow("unit.division", "Division", lessonCount = 3, stars = 3),
                                CourseUnitRow("unit.fractions", "Fractions", lessonCount = 5, stars = 2),
                            ),
                            challenge = Exercise(
                                id = "ex.grade3-challenge",
                                title = "Course challenge",
                                questionIds = emptyList(),
                            ),
                        ),
                        actions = CourseActions.Noop,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "6-unit-screen", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6UnitScreen() {
        DynamicTheme(darkTheme = true) {
            UnitScreenContent(
                title = "Multiplication",
                deadlineEpochDay = null,
                lessons = listOf(
                    UnitLessonUi("lesson.mult-intro", "Introduction to multiplication", videoCount = 2, hasExercise = true, stars = 3),
                    UnitLessonUi("lesson.mult-facts", "Multiplication facts", videoCount = 1, hasExercise = true, stars = 2),
                    UnitLessonUi("lesson.mult-word", "Word problems", videoCount = 1, hasExercise = false, stars = 0),
                ),
                quizTitle = "Unit quiz",
                onNavigateBack = {},
                onLessonClick = {},
                onQuizClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-lesson-screen", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7LessonScreen() {
        DynamicTheme(darkTheme = true) {
            LessonScreenContent(
                title = "Introduction to multiplication",
                videos = listOf(
                    VideoRef("https://example.com/mult-intro", "Multiplication as groups", 245),
                    VideoRef("https://example.com/mult-array", "Arrays and rows", 187),
                ),
                exerciseTitle = "Practice multiplication",
                onNavigateBack = {},
                onVideoClick = {},
                onExerciseClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-k2-lesson", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8K2Lesson() {
        DynamicTheme(darkTheme = true) {
            K2LessonContent(
                backStack = rememberNavBackStack<Route>(Route.Home, Route.K2Lesson("lesson.k2-count")),
                title = "Counting to 10",
                hasVideo = true,
                hasExercise = true,
                onWatch = {},
                onPlay = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "9-k2-reward", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9K2Reward() {
        DynamicTheme(darkTheme = true) {
            K2RewardPage(
                backStack = rememberNavBackStack<Route>(Route.Home, Route.K2Reward(3)),
                stars = 3,
            )
        }
    }

    @PreviewTest
    @Preview(name = "10-results", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10Results() {
        DynamicTheme(darkTheme = true) {
            ResultsContent(
                backStack = rememberNavBackStack<Route>(Route.Home, Route.Results(4, 3, 2)),
                correct = 3,
                total = 4,
                stars = 2,
                streak = 12,
                onKeepGoing = {},
                onHome = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-parent-gate", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11ParentGate() {
        DynamicTheme(darkTheme = true) {
            ParentGateContent(onVerify = { it == "1234" }, onCancel = {}, onSuccess = {})
        }
    }

    @PreviewTest
    @Preview(name = "12-parent", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12Parent() {
        DynamicTheme(darkTheme = true) {
            ParentContent(
                backStack = rememberNavBackStack<Route>(Route.Home, Route.Parent),
                initialName = "Ava",
                gradeLevel = 3,
                bandOverride = null,
                activeBandLabel = "Explorer",
                dailyGoal = 3,
                streak = 12,
                totalStars = 48,
                practiced = 6,
                courses = listOf(
                    ParentCourseUi(
                        title = "3rd grade math",
                        units = listOf(
                            ParentUnitUi("unit.multiplication", "Multiplication", deadlineLabel = "Feb 20, 2026"),
                            ParentUnitUi("unit.division", "Division", deadlineLabel = null),
                        ),
                    ),
                ),
                onNameChange = {},
                onGradeChange = {},
                onBandChange = {},
                onDailyGoalChange = {},
                onRemoveDeadline = {},
                onPickDeadline = {},
                onSetPin = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "13-badges", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview13Badges() {
        DynamicTheme(darkTheme = true) {
            BadgesContent(
                backStack = rememberNavBackStack<Route>(Route.Home, Route.Badges),
                isK2 = false,
                statuses = listOf(
                    AchievementStatus(Achievement("first-star", "First star", "Earn your first star"), progress = 1, isUnlocked = true),
                    AchievementStatus(Achievement("stars-10", "Ten stars", "Earn 10 stars", targetProgress = 10), progress = 4, isUnlocked = false),
                    AchievementStatus(Achievement("streak-3", "Three-day streak", "Practice 3 days in a row", targetProgress = 3), progress = 3, isUnlocked = true),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "14-deadline-date-picker-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview14DeadlineDatePicker() {
        DynamicTheme(darkTheme = true) {
            // Fixed initial date (2026-02-20) so the calendar never reads the host clock.
            DeadlineDatePickerContent(
                initialDateMillis = 1_771_545_600_000L,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "15-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview15Loading() {
        DynamicTheme(darkTheme = true) {
            EducationLoadingScreen()
        }
    }
}
