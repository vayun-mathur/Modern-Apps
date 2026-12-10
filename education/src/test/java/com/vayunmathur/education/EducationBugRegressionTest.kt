package com.vayunmathur.education

import com.vayunmathur.education.data.ContentRepository
import com.vayunmathur.education.data.Learner
import com.vayunmathur.education.domain.NumericAnswer
import com.vayunmathur.education.domain.NumericQuestion
import com.vayunmathur.education.domain.Prompt
import com.vayunmathur.education.domain.isCorrect
import com.vayunmathur.education.intents.EducationProgressSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

        val activeData = EducationProgressSummary.build(
            learner = active,
            progress = emptyList(),
            content = ContentRepository(emptyList()),
            deadlines = emptyList(),
            todayEpochDay = today,
        )
        assertEquals(5, activeData.streakDays)

        val expiredData = EducationProgressSummary.build(
            learner = expired,
            progress = emptyList(),
            content = ContentRepository(emptyList()),
            deadlines = emptyList(),
            todayEpochDay = today,
        )
        assertEquals(0, expiredData.streakDays)
    }
}
