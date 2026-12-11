package com.vayunmathur.education

import com.vayunmathur.education.data.ContentRepository
import com.vayunmathur.education.data.Learner
import com.vayunmathur.education.domain.ChoiceAnswer
import com.vayunmathur.education.domain.MatchingAnswer
import com.vayunmathur.education.domain.MultiChoiceAnswer
import com.vayunmathur.education.domain.NumericAnswer
import com.vayunmathur.education.domain.NumericQuestion
import com.vayunmathur.education.domain.OrderingAnswer
import com.vayunmathur.education.domain.Prompt
import com.vayunmathur.education.domain.TextAnswer
import com.vayunmathur.education.domain.TraceAnswer
import com.vayunmathur.education.domain.isCorrect
import com.vayunmathur.education.intents.EducationProgressSummary
import com.vayunmathur.education.ui.answerMapSaver
import com.vayunmathur.education.ui.isAllowedVideoUrl
import com.vayunmathur.education.ui.mutableStateMapOfAnswers
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class EducationBugRegressionTest {
    @Test
    fun numericQuestionRejectsNonFiniteAnswersAndNegativeTolerance() {
        val q = NumericQuestion(id = "q1", skillId = "s1", prompt = Prompt("2+2?"), answer = 4.0, tolerance = 0.01)
        assertTrue(q.isCorrect(NumericAnswer(4.0)))
        assertFalse(q.isCorrect(NumericAnswer(Double.NaN)))
        assertFalse(q.isCorrect(NumericAnswer(Double.POSITIVE_INFINITY)))
        assertFalse(q.isCorrect(NumericAnswer(Double.NEGATIVE_INFINITY)))

        val badTol = q.copy(tolerance = -1.0)
        assertFalse(badTol.isCorrect(NumericAnswer(4.0)))

        val infQ = q.copy(answer = Double.POSITIVE_INFINITY)
        assertFalse(infQ.isCorrect(NumericAnswer(Double.POSITIVE_INFINITY)))
    }

    @Test
    fun progressSummaryZerosExpiredStreakWhenLastActivityDayIsRecorded() {
        val today = 20_000L
        val active = Learner(name = "Ada", gradeLevel = 4, streakCount = 5, lastActivityEpochDay = today - 1)
        val expired = Learner(name = "Ada", gradeLevel = 4, streakCount = 5, lastActivityEpochDay = today - 2)

        val activeData =
            EducationProgressSummary.build(
                learner = active,
                progress = emptyList(),
                content = ContentRepository(emptyList()),
                deadlines = emptyList(),
                todayEpochDay = today,
            )
        assertEquals(5, activeData.streakDays)

        val expiredData =
            EducationProgressSummary.build(
                learner = expired,
                progress = emptyList(),
                content = ContentRepository(emptyList()),
                deadlines = emptyList(),
                todayEpochDay = today,
            )
        assertEquals(0, expiredData.streakDays)
    }

    @Test
    fun answerMapSaverRoundTripsAllAnswerTypesAndRecoversFromCorruption() {
        val saver = answerMapSaver()
        val original =
            mutableStateMapOfAnswers().apply {
                put("mc", ChoiceAnswer(2))
                put("ms", MultiChoiceAnswer(setOf(0, 3)))
                put("num", NumericAnswer(3.5))
                put("txt", TextAnswer("Paris"))
                put("ord", OrderingAnswer(listOf(2, 0, 1)))
                put("mat", MatchingAnswer(listOf(1, 0)))
                put("tr", TraceAnswer)
                put("empty", null)
            }
        val scope =
            androidx.compose.runtime.saveable
                .SaverScope { true }
        val saved = with(saver) { scope.save(original) }
        assertNotNull(saved)
        val restored = saver.restore(saved)
        assertNotNull(restored)
        assertEquals(original.toMap(), restored.toMap())

        val recovered = saver.restore("not-valid-json{{{")
        assertNotNull(recovered)
        assertTrue(recovered.isEmpty())
    }

    @Test
    fun videoUrlAllowlistAcceptsHttpAndHttpsOnly() {
        assertTrue(isAllowedVideoUrl("https://education.maproj.org/abc.mp4"))
        assertTrue(isAllowedVideoUrl("http://127.0.0.1:9/count.mp4"))
        assertFalse(isAllowedVideoUrl("file:///etc/passwd"))
        assertFalse(isAllowedVideoUrl("content://com.vayunmathur.education/secret"))
        assertFalse(isAllowedVideoUrl("javascript:alert(1)"))
        assertFalse(isAllowedVideoUrl(""))
    }
}
