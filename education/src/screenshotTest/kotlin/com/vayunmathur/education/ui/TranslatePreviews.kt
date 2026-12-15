package com.vayunmathur.education.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.Choice
import com.vayunmathur.education.domain.Course
import com.vayunmathur.education.domain.CourseUnit
import com.vayunmathur.education.domain.Exercise
import com.vayunmathur.education.domain.Lesson
import com.vayunmathur.education.domain.MatchingQuestion
import com.vayunmathur.education.domain.ModuleType
import com.vayunmathur.education.domain.MultipleChoiceQuestion
import com.vayunmathur.education.domain.NumericQuestion
import com.vayunmathur.education.domain.OrderingAnswer
import com.vayunmathur.education.domain.OrderingQuestion
import com.vayunmathur.education.domain.Prompt
import com.vayunmathur.education.domain.ShortTextQuestion
import com.vayunmathur.education.domain.Subject
import com.vayunmathur.education.domain.TextAnswer
import com.vayunmathur.education.domain.TracingQuestion
import com.vayunmathur.education.domain.VideoRef
import com.vayunmathur.education.platform.CourseActions
import com.vayunmathur.education.platform.CourseUiState
import com.vayunmathur.education.platform.HomeActions
import com.vayunmathur.education.platform.HomeCourse
import com.vayunmathur.education.platform.HomeDeadline
import com.vayunmathur.education.platform.HomeSection
import com.vayunmathur.education.platform.HomeUiState
import com.vayunmathur.education.platform.QuizActions
import com.vayunmathur.education.platform.QuizUiState
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.Achievement
import com.vayunmathur.library.util.AchievementStatus
import com.vayunmathur.library.util.rememberNavBackStack

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Fixed reference date (2026-02-20) so deadline chips render deterministically. */
private const val FIXED_TODAY_EPOCH_DAY = 20_504L

/**
 * Non-store translation-context previews for `:education` (`group = "translate"`).
 *
 * Covers every remaining UI string (deadlines, empty/error states, explorer/K-2 shells,
 * quiz input variants, results tiers, parent security, video states, and snackbars) so
 * `metadata_data/photos/education/strings.json` gives translators an exact red-box crop
 * for every translatable UI string without cluttering F-Droid store listings.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-scholar-deadlines", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90ScholarDeadlines() {
        DynamicTheme(darkTheme = true) {
            ScholarHomeScreen(
                state = HomeUiState(
                    learnerName = "Ava",
                    streakCount = 12,
                    totalStars = 48,
                    todayEpochDay = FIXED_TODAY_EPOCH_DAY,
                    deadlines = listOf(
                        HomeDeadline(
                            id = 1L,
                            title = "Multiplication",
                            dueEpochDay = FIXED_TODAY_EPOCH_DAY - 2L,
                            moduleType = ModuleType.UNIT,
                            moduleId = "unit.mult",
                        ),
                        HomeDeadline(
                            id = 2L,
                            title = "Fractions",
                            dueEpochDay = FIXED_TODAY_EPOCH_DAY,
                            moduleType = ModuleType.UNIT,
                            moduleId = "unit.frac",
                        ),
                        HomeDeadline(
                            id = 3L,
                            title = "Division",
                            dueEpochDay = FIXED_TODAY_EPOCH_DAY + 1L,
                            moduleType = ModuleType.UNIT,
                            moduleId = "unit.div",
                        ),
                        HomeDeadline(
                            id = 4L,
                            title = stringResource(R.string.assignment),
                            dueEpochDay = FIXED_TODAY_EPOCH_DAY + 4L,
                            moduleType = null,
                            moduleId = "unit.missing",
                        ),
                    ),
                    sections = listOf(
                        HomeSection(
                            subject = Subject.SOCIAL_STUDIES,
                            courses = listOf(
                                HomeCourse("course.world-history", "World history", 4),
                            ),
                        ),
                        HomeSection(
                            subject = Subject.COMPUTING,
                            courses = listOf(
                                HomeCourse("course.cs-basics", "Computing basics", 3),
                            ),
                        ),
                    ),
                ),
                actions = HomeActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-scholar-empty-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ScholarEmptyError() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ScholarHomeScreen(
                    state = HomeUiState(
                        learnerName = "",
                        streakCount = 0,
                        totalStars = 0,
                        sections = emptyList(),
                    ),
                    actions = HomeActions.Noop,
                )
                Snackbar(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp),
                ) {
                    Text(stringResource(R.string.failed_to_load_data))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-explorer-home", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ExplorerHome() {
        val sampleUnits = listOf(
            CourseUnit("u1", "Multiplication", lessons = emptyList()),
            CourseUnit("u2", "Division", lessons = emptyList()),
            CourseUnit("u3", "Fractions", lessons = emptyList()),
            CourseUnit("u4", "Area", lessons = emptyList()),
        )
        val mathCourse = Course(
            id = "c.math3",
            subject = Subject.MATH,
            title = "3rd grade math",
            gradeLevel = 3,
            units = sampleUnits,
        )
        DynamicTheme(darkTheme = true) {
            ExplorerHomeContent(
                learnerName = "Ava",
                streakCount = 5,
                totalStars = 24,
                query = "",
                onQueryChange = {},
                continueUnitTitle = "Multiplication",
                subjects = listOf(Subject.MATH),
                courses = listOf(mathCourse),
                onBadgesClick = {},
                onSettingsClick = {},
                onContinueClick = {},
                onCourseClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-explorer-home-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93ExplorerHomeEmpty() {
        DynamicTheme(darkTheme = true) {
            ExplorerHomeContent(
                learnerName = "",
                streakCount = 0,
                totalStars = 0,
                query = "",
                onQueryChange = {},
                continueUnitTitle = null,
                subjects = emptyList(),
                courses = emptyList(),
                onBadgesClick = {},
                onSettingsClick = {},
                onContinueClick = {},
                onCourseClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-explorer-home-no-matches", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94ExplorerHomeNoMatches() {
        DynamicTheme(darkTheme = true) {
            ExplorerHomeContent(
                learnerName = "Ava",
                streakCount = 5,
                totalStars = 24,
                query = "astronomy",
                onQueryChange = {},
                continueUnitTitle = null,
                subjects = listOf(Subject.MATH),
                courses = emptyList(),
                onBadgesClick = {},
                onSettingsClick = {},
                onContinueClick = {},
                onCourseClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-explorer-course", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95ExplorerCourse() {
        val unit1 = CourseUnit("u1", "Multiplication", lessons = listOf(Lesson("l1", "Groups")))
        val unit2 = CourseUnit("u2", "Division", lessons = listOf(Lesson("l2", "Equal shares")))
        DynamicTheme(darkTheme = true) {
            ExplorerCourseContent(
                title = "3rd grade math",
                available = true,
                courseId = "c.math3",
                subject = Subject.MATH,
                units = listOf(
                    ExplorerUnitUi(unit1, stars = 3),
                    ExplorerUnitUi(unit2, stars = 1),
                ),
                nextUnitId = unit2.id,
                challenge = Exercise(id = "ch.math3", title = "", questionIds = emptyList()),
                onNavigateBack = {},
                onUnitClick = {},
                onChallengeClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-explorer-course-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96ExplorerCourseUnavailable() {
        DynamicTheme(darkTheme = true) {
            ExplorerCourseContent(
                title = stringResource(R.string.topic),
                available = false,
                courseId = null,
                subject = null,
                units = emptyList(),
                nextUnitId = null,
                challenge = null,
                onNavigateBack = {},
                onUnitClick = {},
                onChallengeClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-course-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97CourseUnavailable() {
        DynamicTheme(darkTheme = true) {
            ScholarCourseScreen(
                state = CourseUiState(
                    title = stringResource(R.string.course),
                    available = false,
                ),
                actions = CourseActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-unit-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98UnitUnavailable() {
        DynamicTheme(darkTheme = true) {
            UnitScreenContent(
                title = stringResource(R.string.unit),
                available = false,
                deadlineEpochDay = null,
                lessons = emptyList(),
                quizTitle = null,
                onNavigateBack = {},
                onLessonClick = {},
                onQuizClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-lesson-start-exercise", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99LessonStartExercise() {
        DynamicTheme(darkTheme = true) {
            LessonScreenContent(
                title = "Fractions",
                videos = listOf(
                    VideoRef("https://example.com/fractions", "Intro to fractions", 190),
                ),
                exerciseTitle = "",
                onNavigateBack = {},
                onVideoClick = {},
                onExerciseClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "910-lesson-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview910LessonUnavailable() {
        DynamicTheme(darkTheme = true) {
            LessonScreenContent(
                title = stringResource(R.string.lesson),
                available = false,
                videos = emptyList(),
                exerciseTitle = null,
                onNavigateBack = {},
                onVideoClick = {},
                onExerciseClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "911-quiz-hint-numeric", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview911QuizHintNumeric() {
        val question = NumericQuestion(
            id = "q.perimeter",
            skillId = "skill.perimeter",
            prompt = Prompt("A square has sides of length 4 cm. What is its perimeter?"),
            answer = 16.0,
            unit = "cm",
            hints = listOf("Add all four equal sides together."),
            explanation = "4 + 4 + 4 + 4 = 16 cm.",
        )
        DynamicTheme(darkTheme = true) {
            QuizScreen(
                state = QuizUiState(
                    title = stringResource(R.string.practice),
                    questions = listOf(question),
                ),
                actions = QuizActions.Noop,
                initialIndex = 0,
                initialChecked = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "912-quiz-wrong-finish", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview912QuizWrongFinish() {
        val question = ShortTextQuestion(
            id = "q.bio",
            skillId = "skill.plants",
            prompt = Prompt("What process do plants use to make food from sunlight?"),
            acceptedAnswers = listOf("photosynthesis"),
            explanation = "Plants use photosynthesis to turn light into chemical energy.",
        )
        DynamicTheme(darkTheme = true) {
            QuizScreen(
                state = QuizUiState(
                    title = "Plant biology",
                    questions = listOf(question),
                ),
                actions = QuizActions.Noop,
                initialIndex = 0,
                initialChecked = true,
                initialAnswers = mapOf("q.bio" to TextAnswer("respiration")),
            )
        }
    }

    @PreviewTest
    @Preview(name = "913-quiz-ordering", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview913QuizOrdering() {
        val question = OrderingQuestion(
            id = "q.order",
            skillId = "skill.order",
            prompt = Prompt("Put the numbers in order from smallest to largest."),
            items = listOf("2", "5", "9"),
        )
        DynamicTheme(darkTheme = true) {
            QuizScreen(
                state = QuizUiState(
                    title = "Ordering numbers",
                    questions = listOf(question),
                ),
                actions = QuizActions.Noop,
                initialIndex = 0,
                initialChecked = false,
                initialAnswers = mapOf("q.order" to OrderingAnswer(listOf(1, 2, 0))),
            )
        }
    }

    @PreviewTest
    @Preview(name = "914-quiz-matching", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview914QuizMatching() {
        val question = MatchingQuestion(
            id = "q.match",
            skillId = "skill.habitats",
            prompt = Prompt("Match each animal to its habitat."),
            left = listOf("Whale", "Camel"),
            right = listOf("Ocean", "Desert"),
            correctRightForLeft = listOf(0, 1),
        )
        DynamicTheme(darkTheme = true) {
            QuizScreen(
                state = QuizUiState(
                    title = "Animal habitats",
                    questions = listOf(question),
                ),
                actions = QuizActions.Noop,
                initialIndex = 0,
                initialChecked = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "915-quiz-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview915QuizEmpty() {
        DynamicTheme(darkTheme = true) {
            QuizScreen(
                state = QuizUiState(
                    title = stringResource(R.string.practice),
                    questions = emptyList(),
                ),
                actions = QuizActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "916-k2-quiz-tracing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview916K2QuizTracing() {
        val question = TracingQuestion(
            id = "q.trace.a",
            skillId = "skill.letters",
            prompt = Prompt("Trace the letter A"),
            glyph = "A",
        )
        DynamicTheme(darkTheme = true) {
            K2QuizScreen(
                state = QuizUiState(questions = listOf(question)),
                actions = QuizActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "917-k2-quiz-celebrating", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview917K2QuizCelebrating() {
        val question = MultipleChoiceQuestion(
            id = "q.k.count2",
            skillId = "skill.k2.count",
            prompt = Prompt("How many stars? ⭐⭐"),
            choices = listOf(Choice("1"), Choice("2"), Choice("3")),
            correctIndex = 1,
        )
        DynamicTheme(darkTheme = true) {
            K2QuizScreen(
                state = QuizUiState(questions = listOf(question)),
                actions = QuizActions.Noop,
                initialCelebrating = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "918-k2-quiz-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview918K2QuizEmpty() {
        DynamicTheme(darkTheme = true) {
            K2QuizScreen(
                state = QuizUiState(questions = emptyList()),
                actions = QuizActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "919-k2-home-all-done", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview919K2HomeAllDone() {
        DynamicTheme(darkTheme = true) {
            K2HomeContent(
                avatar = "🦉",
                streakCount = 3,
                totalStars = 6,
                nextLessonTitle = null,
                onBadgesClick = {},
                onSettingsClick = {},
                onLessonClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "920-badges-stickers", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview920BadgesStickers() {
        DynamicTheme(darkTheme = true) {
            BadgesContent(
                backStack = rememberNavBackStack<Route>(Route.Home, Route.Badges),
                isK2 = true,
                statuses = listOf(
                    AchievementStatus(
                        Achievement("first-star", "First star", "Earn your first star"),
                        progress = 1,
                        isUnlocked = true,
                    ),
                    AchievementStatus(
                        Achievement("stars-10", "Ten stars", "Earn 10 stars", targetProgress = 10),
                        progress = 4,
                        isUnlocked = false,
                    ),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "921-results-perfect", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview921ResultsPerfect() {
        DynamicTheme(darkTheme = true) {
            ResultsContent(
                backStack = rememberNavBackStack<Route>(Route.Home, Route.Results(4, 4, 3)),
                correct = 4,
                total = 4,
                stars = 3,
                streak = 12,
                onKeepGoing = {},
                onHome = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "922-results-good", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview922ResultsGood() {
        DynamicTheme(darkTheme = true) {
            ResultsContent(
                backStack = rememberNavBackStack<Route>(Route.Home, Route.Results(4, 2, 1)),
                correct = 2,
                total = 4,
                stars = 1,
                streak = 12,
                onKeepGoing = {},
                onHome = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "923-results-keep-practicing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview923ResultsKeepPracticing() {
        DynamicTheme(darkTheme = true) {
            ResultsContent(
                backStack = rememberNavBackStack<Route>(Route.Home, Route.Results(4, 0, 0)),
                correct = 0,
                total = 4,
                stars = 0,
                streak = 12,
                onKeepGoing = {},
                onHome = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "924-parent-gate-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview924ParentGateError() {
        DynamicTheme(darkTheme = true) {
            ParentGateContent(
                onVerify = { false },
                onCancel = {},
                onSuccess = {},
                initialPin = "0000",
                initialError = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "925-parent-security-k", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview925ParentSecurityKindergarten() {
        DynamicTheme(darkTheme = true) {
            ParentContent(
                backStack = rememberNavBackStack<Route>(Route.Home, Route.Parent),
                initialName = "Leo",
                gradeLevel = 0,
                bandOverride = null,
                activeBandLabel = "K-2",
                dailyGoal = 2,
                streak = 3,
                totalStars = 10,
                practiced = 2,
                courses = emptyList(),
                onNameChange = {},
                onGradeChange = {},
                onBandChange = {},
                onDailyGoalChange = {},
                onRemoveDeadline = {},
                onPickDeadline = {},
                onSetPin = {},
                initialPinSaved = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "926-parent-pin-saved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview926ParentPinSaved() {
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
                courses = emptyList(),
                onNameChange = {},
                onGradeChange = {},
                onBandChange = {},
                onDailyGoalChange = {},
                onRemoveDeadline = {},
                onPickDeadline = {},
                onSetPin = {},
                initialPinSaved = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "927-video-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview927VideoError() {
        DynamicTheme(darkTheme = true) {
            VideoPlayerContent(
                title = "Multiplication as groups",
                failed = true,
                buffering = false,
                positionMs = 0L,
                durationMs = 0L,
                onNavigateBack = {},
                onRetry = {},
                onSeek = {},
                onSeekFinished = {},
                surface = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "928-video-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview928VideoLoading() {
        DynamicTheme(darkTheme = true) {
            VideoPlayerContent(
                title = "Multiplication as groups",
                failed = false,
                buffering = true,
                positionMs = 0L,
                durationMs = 245_000L,
                onNavigateBack = {},
                onRetry = {},
                onSeek = {},
                onSeekFinished = {},
                surface = {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    )
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "929-parent-save-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview929ParentSaveError() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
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
                    courses = emptyList(),
                    onNameChange = {},
                    onGradeChange = {},
                    onBandChange = {},
                    onDailyGoalChange = {},
                    onRemoveDeadline = {},
                    onPickDeadline = {},
                    onSetPin = {},
                )
                Snackbar(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp),
                ) {
                    Text(stringResource(R.string.failed_to_save_changes))
                }
            }
        }
    }
}
